package com.desertcomm.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object HardwareKeystore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val MASTER_ALIAS = "DesertComm_v31_MasterKey"
    private const val PREFS_NAME = "desertcomm_secure_prefs"
    private const val KEY_WRAPPED_DTN = "wrapped_dtn_key"
    private const val KEY_WRAPPED_IV = "wrapped_dtn_iv"
    private const val KEY_ANTI_ROLLBACK = "security_patch_version"

    private fun getOrCreateHardwareKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(MASTER_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            MASTER_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                builder.setIsStrongBoxBacked(true)
                keyGen.init(builder.build())
                return keyGen.generateKey()
            } catch (_: Exception) {
                // الرجوع التلقائي إلى TEE إذا لم تتوفر شريحة StrongBox مستقلة
                builder.setIsStrongBoxBacked(false)
            }
        }
        keyGen.init(builder.build())
        return keyGen.generateKey()
    }

    fun getOrCreateDtnStorageKey(context: Context): ByteArray {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encB64 = prefs.getString(KEY_WRAPPED_DTN, null)
        val ivB64 = prefs.getString(KEY_WRAPPED_IV, null)
        val hwKey = getOrCreateHardwareKey()

        if (encB64 != null && ivB64 != null) {
            return runCatching {
                val iv = Base64.decode(ivB64, Base64.NO_WRAP); val enc = Base64.decode(encB64, Base64.NO_WRAP)
                runCatching { val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
                c.updateAAD("farlo_dtn_key_v6".toByteArray(Charsets.UTF_8))
                c.doFinal(enc) }.getOrElse { val c2 = Cipher.getInstance("AES/GCM/NoPadding")
                c2.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
                val leg = c2.doFinal(enc)
                if (leg.size != 32) error("Invalid legacy DTN key")
                val re = Cipher.getInstance("AES/GCM/NoPadding")
                re.init(Cipher.ENCRYPT_MODE, hwKey)
                re.updateAAD("farlo_dtn_key_v6".toByteArray(Charsets.UTF_8))
                val rw = re.doFinal(leg)
                prefs.edit().putString(KEY_WRAPPED_DTN, Base64.encodeToString(rw, Base64.NO_WRAP)).putString(KEY_WRAPPED_IV, Base64.encodeToString(re.iv, Base64.NO_WRAP)).commit()
                leg }
            }.getOrElse { err ->
                throw IllegalStateException("Keystore DTN key decrypt failed; refusing to overwrite existing key", err)
            }
        }

        val rawKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, hwKey)
        cipher.updateAAD("farlo_dtn_key_v6".toByteArray(Charsets.UTF_8))
        val wrapped = cipher.doFinal(rawKey)
        prefs.edit()
            .putString(KEY_WRAPPED_DTN, Base64.encodeToString(wrapped, Base64.NO_WRAP))
            .putString(KEY_WRAPPED_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()
        return rawKey
    }

    fun getOrCreatePermanentId(context: Context, generator: () -> String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString("permanent_dc_id", null)?.let { return it }
        val newId = generator()
        prefs.edit().putString("permanent_dc_id", newId).apply()
        return newId
    }

    fun getSavedPeerIds(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EncryptedMetadataStore.getStringSet(prefs, "saved_peer_ids").sorted()
    }

    fun savePeerId(context: Context, peerId: String): List<String> {
        val clean = peerId.trim().uppercase()
        if (!clean.startsWith("DC-")) return getSavedPeerIds(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = EncryptedMetadataStore.getStringSet(prefs, "saved_peer_ids").toMutableSet()
        if (updated.add(clean)) {
            EncryptedMetadataStore.putStringSet(prefs, "saved_peer_ids", updated)
        }
        return updated.sorted()
    }

    fun getAllNicknames(context: Context): Map<String, String> =
        EncryptedMetadataStore.getStringMap(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "peer_nicknames")

    fun setPeerNickname(context: Context, peerId: String, nickname: String): Map<String, String> {
        val cleanId = peerId.trim().uppercase()
        val cleanName = nickname.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = getAllNicknames(context).toMutableMap()
        if (cleanName.isEmpty()) {
            map.remove(cleanId)
        } else {
            map[cleanId] = cleanName
        }
        EncryptedMetadataStore.putStringMap(prefs, "peer_nicknames", map)
        return map
    }

    fun persistDtnBundles(context: Context, bundles: List<ByteArray>) {
        val file = java.io.File(context.filesDir, "farlo_dtn_queue.bin")
        val tmp = java.io.File(context.filesDir, "farlo_dtn_queue.bin.tmp")
        var totalBytes = 0
        val capped = mutableListOf<ByteArray>()
        for (b in bundles) {
            if (b.size in 1..65_536 && totalBytes + b.size <= 4 * 1024 * 1024) {
                capped.add(b)
                totalBytes += b.size
            }
        }
        runCatching {
            val baos = java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(baos).use { dos -> dos.writeInt(capped.size)
            for (b in capped) { dos.writeInt(b.size)
            dos.write(b) } }
            val enc = encryptKeystoreAad(baos.toByteArray(), "farlo_dtn_queue_v6") ?: return@runCatching
            tmp.writeText(enc, Charsets.UTF_8)
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("persisted_dtn_bundles")) prefs.edit().remove("persisted_dtn_bundles").apply()
    }

    fun isScreenSecurityEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("screen_security_enabled", true)
    }

    fun getMyDisplayName(context: Context): String {
        return EncryptedMetadataStore.getString(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "my_display_name", "").trim()
    }

    fun setMyDisplayName(context: Context, name: String) {
        EncryptedMetadataStore.putString(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "my_display_name", name.trim().take(40))
    }

    fun getAllPeerProfileNames(context: Context): Map<String, String> {
        val mainPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = EncryptedMetadataStore.getStringMap(mainPrefs, "peer_profile_names_map").toMutableMap()
        val legPrefs = context.getSharedPreferences("farlo_profile_names", Context.MODE_PRIVATE)
        if (legPrefs.all.isNotEmpty()) {
            legPrefs.all.forEach { (k, v) -> if (v is String && v.isNotBlank()) map[k.uppercase()] = v }
            EncryptedMetadataStore.putStringMap(mainPrefs, "peer_profile_names_map", map)
            legPrefs.edit().clear().apply()
        }
        return map
    }

    fun setPeerProfileName(context: Context, peerId: String, name: String) {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return
        val mainPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = getAllPeerProfileNames(context).toMutableMap()
        map[peerId.trim().uppercase()] = clean
        EncryptedMetadataStore.putStringMap(mainPrefs, "peer_profile_names_map", map)
    }

    fun getHiddenChats(context: Context): Set<String> {
        return EncryptedMetadataStore.getStringSet(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "hidden_chats_v1").map { it.uppercase() }.toSet()
    }

    fun hideChatFromList(context: Context, chatId: String): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = getHiddenChats(context).toMutableSet()
        set.add(chatId.trim().uppercase())
        EncryptedMetadataStore.putStringSet(prefs, "hidden_chats_v1", set)
        return set
    }

    fun unhideChat(context: Context, chatId: String): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = getHiddenChats(context).toMutableSet()
        if (set.remove(chatId.trim().uppercase())) {
            EncryptedMetadataStore.putStringSet(prefs, "hidden_chats_v1", set)
        }
        return set
    }

    fun setScreenSecurityEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("screen_security_enabled", enabled).apply()
    }

    fun loadPersistedDtnBundles(context: Context): List<ByteArray> {
        val file = java.io.File(context.filesDir, "farlo_dtn_queue.bin")
        if (file.exists()) {
            return runCatching {
                val rawFile = file.readBytes()
                val isEnc = rawFile.size > 4 && rawFile[0] == 'e'.code.toByte() && rawFile[1] == 'n'.code.toByte() && rawFile[2] == 'c'.code.toByte() && rawFile[3] == ':'.code.toByte()
                val plainBytes = if (isEnc) (decryptKeystoreAad(String(rawFile, Charsets.UTF_8), "farlo_dtn_queue_v6") ?: return@runCatching emptyList()) else rawFile
                val parsed = java.io.DataInputStream(java.io.ByteArrayInputStream(plainBytes)).use { dis ->
                    val count = dis.readInt().coerceIn(0, 2048)
                    val out = ArrayList<ByteArray>(count)
                    var total = 0
                    repeat(count) {
                        val len = dis.readInt()
                        if (len !in 1..65_536 || total + len > 4 * 1024 * 1024) return@use out
                        val buf = ByteArray(len); dis.readFully(buf); out.add(buf); total += len
                    }
                    out
                }
                if (!isEnc && parsed.isNotEmpty()) persistDtnBundles(context, parsed)
                parsed
            }.getOrDefault(emptyList())
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet("persisted_dtn_bundles", emptySet()) ?: emptySet()
        val migrated = raw.mapNotNull { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
        if (migrated.isNotEmpty()) persistDtnBundles(context, migrated)
        return migrated
    }


    fun saveEncryptedHistory(context: Context, serialized: String) {
        runCatching {
            val hwKey = getOrCreateHardwareKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, hwKey)
            cipher.updateAAD("farlo_chat_history_v6".toByteArray(Charsets.UTF_8))
            val ct = cipher.doFinal(serialized.toByteArray(Charsets.UTF_8))
            val out = ByteArray(1 + cipher.iv.size + ct.size)
            out[0] = cipher.iv.size.toByte()
            System.arraycopy(cipher.iv, 0, out, 1, cipher.iv.size)
            System.arraycopy(ct, 0, out, 1 + cipher.iv.size, ct.size)
            val target = File(context.filesDir, "desertcomm_chats.enc")
            val tmp = File(context.filesDir, "desertcomm_chats.enc.tmp")
            tmp.writeBytes(out)
            if (!tmp.renameTo(target)) { target.writeBytes(out); runCatching { tmp.delete() } }
        }
    }

    fun loadEncryptedHistory(context: Context): String? = runCatching {
        val f = File(context.filesDir, "desertcomm_chats.enc")
        if (!f.exists()) return@runCatching null
        val raw = f.readBytes()
        if (raw.size < 16) return@runCatching null
        val ivLen = raw[0].toInt() and 0xFF
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ct = raw.copyOfRange(1 + ivLen, raw.size)
        val hwKey = getOrCreateHardwareKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        runCatching { cipher.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
        cipher.updateAAD("farlo_chat_history_v6".toByteArray(Charsets.UTF_8))
        String(cipher.doFinal(ct), Charsets.UTF_8) }.getOrElse { val c2 = Cipher.getInstance("AES/GCM/NoPadding")
        c2.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
        val leg = String(c2.doFinal(ct), Charsets.UTF_8)
        if (!leg.trimStart().startsWith("{") && !leg.trimStart().startsWith("[") && !leg.startsWith("JSON_V5|")) error("Invalid history JSON")
        saveEncryptedHistory(context, leg)
        leg }
    }.getOrNull()

    fun getOrCreateStaticKeypair(context: Context, keygen: () -> Pair<ByteArray, ByteArray>): Pair<ByteArray, ByteArray> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encPrivB64 = prefs.getString("wrapped_static_priv", null)
        val ivB64 = prefs.getString("wrapped_static_iv", null)
        val pubB64 = prefs.getString("static_pub_b64", null)
        val hwKey = getOrCreateHardwareKey()

        if (encPrivB64 != null && ivB64 != null && pubB64 != null) {
            return runCatching {
                val iv = Base64.decode(ivB64, Base64.NO_WRAP); val enc = Base64.decode(encPrivB64, Base64.NO_WRAP)
                val priv = runCatching { val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
                c.updateAAD("farlo_static_priv_v6".toByteArray(Charsets.UTF_8))
                c.doFinal(enc) }.getOrElse { val c2 = Cipher.getInstance("AES/GCM/NoPadding")
                c2.init(Cipher.DECRYPT_MODE, hwKey, GCMParameterSpec(128, iv))
                val leg = c2.doFinal(enc)
                if (leg.size != 32) error("Invalid legacy static key")
                val re = Cipher.getInstance("AES/GCM/NoPadding")
                re.init(Cipher.ENCRYPT_MODE, hwKey)
                re.updateAAD("farlo_static_priv_v6".toByteArray(Charsets.UTF_8))
                val rw = re.doFinal(leg)
                prefs.edit().putString("wrapped_static_priv", Base64.encodeToString(rw, Base64.NO_WRAP)).putString("wrapped_static_iv", Base64.encodeToString(re.iv, Base64.NO_WRAP)).commit()
                leg }
                val pub = Base64.decode(pubB64, Base64.NO_WRAP)
                priv to pub
            }.getOrElse { err ->
                throw IllegalStateException("Keystore static identity decrypt failed; refusing to overwrite existing key", err)
            }
        }

        val (priv, pub) = keygen()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, hwKey)
        cipher.updateAAD("farlo_static_priv_v6".toByteArray(Charsets.UTF_8))
        val wrapped = cipher.doFinal(priv)
        prefs.edit()
            .putString("wrapped_static_priv", Base64.encodeToString(wrapped, Base64.NO_WRAP))
            .putString("wrapped_static_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("static_pub_b64", Base64.encodeToString(pub, Base64.NO_WRAP))
            .commit()
        return priv to pub
    }


    @Synchronized
    fun getPeerPublicKey(context: Context, peerId: String): ByteArray? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val b64 = prefs.getString("pub_${peerId.trim().uppercase()}", null) ?: return null
        return runCatching { Base64.decode(b64, Base64.NO_WRAP) }.getOrNull()?.takeIf { it.size == 32 }
    }

    fun getBlockedPeers(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EncryptedMetadataStore.getStringSet(prefs, "blocked_peers")
    }

    fun setPeerBlocked(context: Context, peerId: String, blocked: Boolean): Set<String> {
        val clean = peerId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = getBlockedPeers(context).toMutableSet()
        if (blocked) updated.add(clean) else updated.remove(clean)
        EncryptedMetadataStore.putStringSet(prefs, "blocked_peers", updated)
        return updated
    }

    fun removeSavedPeer(context: Context, peerId: String): List<String> {
        val clean = peerId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = EncryptedMetadataStore.getStringSet(prefs, "saved_peer_ids").toMutableSet()
        updated.remove(clean)
        EncryptedMetadataStore.putStringSet(prefs, "saved_peer_ids", updated)
        return updated.sorted()
    }

    fun isDarkMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("ui_dark_mode", true)

    fun setDarkMode(context: Context, dark: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("ui_dark_mode", dark).apply()
    }

    fun isReadReceiptsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("privacy_read_receipts", true)

    fun setReadReceiptsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("privacy_read_receipts", enabled).apply()
    }

    fun isPresenceEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("privacy_presence_enabled", true)

    fun setPresenceEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("privacy_presence_enabled", enabled).apply()
    }

    fun getMyBio(context: Context): String =
        EncryptedMetadataStore.getString(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "my_profile_bio", "")

    fun setMyBio(context: Context, bio: String) {
        EncryptedMetadataStore.putString(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "my_profile_bio", bio.trim().take(120))
    }

    fun getMyAvatarB64(context: Context): String =
        EncryptedMetadataStore.getString(context.getSharedPreferences("farlo_avatars", Context.MODE_PRIVATE), "SELF_AVATAR", "")

    fun setMyAvatarB64(context: Context, b64: String) {
        EncryptedMetadataStore.putString(context.getSharedPreferences("farlo_avatars", Context.MODE_PRIVATE), "SELF_AVATAR", b64.take(32_000))
    }

    fun setPeerBio(context: Context, peerId: String, bio: String) {
        val mainPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = getAllPeerBios(context).toMutableMap()
        map[peerId.trim().uppercase()] = bio.trim().take(120)
        EncryptedMetadataStore.putStringMap(mainPrefs, "peer_bios_map", map)
    }

    fun getAllPeerBios(context: Context): Map<String, String> {
        val mainPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = EncryptedMetadataStore.getStringMap(mainPrefs, "peer_bios_map").toMutableMap()
        val legPrefs = context.getSharedPreferences("farlo_peer_bios", Context.MODE_PRIVATE)
        if (legPrefs.all.isNotEmpty()) {
            legPrefs.all.forEach { (k, v) -> if (v is String && v.isNotBlank()) map[k.uppercase()] = v }
            EncryptedMetadataStore.putStringMap(mainPrefs, "peer_bios_map", map)
            legPrefs.edit().clear().apply()
        }
        return map
    }

    fun setPeerAvatarB64(context: Context, peerId: String, b64: String) {
        val norm = peerId.trim().uppercase()
        if (b64.length > 32_000) return
        val avPrefs = context.getSharedPreferences("farlo_avatars", Context.MODE_PRIVATE)
        EncryptedMetadataStore.putString(avPrefs, "PEER_$norm", b64)
    }

    fun getAllPeerAvatars(context: Context): Map<String, String> {
        val avPrefs = context.getSharedPreferences("farlo_avatars", Context.MODE_PRIVATE)
        val res = mutableMapOf<String, String>()
        avPrefs.all.keys.toList().forEach { k ->
            if (k.startsWith("enc_meta_PEER_")) {
                val peerKey = k.removePrefix("enc_meta_PEER_")
                val v = EncryptedMetadataStore.getString(avPrefs, "PEER_$peerKey", "")
                if (v.isNotBlank()) res[peerKey.uppercase()] = v
            } else if (k.startsWith("PEER_")) {
                val peerKey = k.removePrefix("PEER_")
                val v = EncryptedMetadataStore.getString(avPrefs, k, "")
                if (v.isNotBlank()) res[peerKey.uppercase()] = v
            }
        }
        return res
    }

    fun isMuted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("notif_muted", false)

    fun setMuted(context: Context, muted: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("notif_muted", muted).apply()
    }

    fun getAllGroups(context: Context): Map<String, String> =
        EncryptedMetadataStore.getStringMap(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), "saved_groups")

    fun saveGroup(context: Context, groupId: String, groupName: String, groupKey32: ByteArray): Map<String, String> {
        val cleanId = groupId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = getAllGroups(context).toMutableMap()
        map[cleanId] = groupName.trim().ifEmpty { cleanId }
        EncryptedMetadataStore.putStringMap(prefs, "saved_groups", map)
        prefs.edit().putString("grp_key_$cleanId", encryptKeystoreAad(groupKey32, "grp_key|$cleanId") ?: return map).apply()
        return map
    }

    fun getGroupKey(context: Context, groupId: String): ByteArray? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val b64 = prefs.getString("grp_key_${groupId.trim().uppercase()}", null) ?: return null
        val cleanId = groupId.trim().uppercase()
        val raw = decryptKeystoreAad(b64, "grp_key|$cleanId")?.takeIf { it.size == 32 } ?: return null
        return raw
    }

    fun getGroupEpoch(context: Context, groupId: String): Int {
        val cleanId = groupId.trim().uppercase()
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt("grp_epoch_$cleanId", 1).coerceAtLeast(1)
    }

    fun rotateGroupKey(context: Context, groupId: String, newKey32: ByteArray, newEpoch: Int) {
        val cleanIdCheck = groupId.trim().uppercase()
        val prevKey = getGroupKey(context, cleanIdCheck)
        val prevEpoch = getGroupEpoch(context, cleanIdCheck)
        val sameKeyAndEpoch = prevKey != null && prevKey.contentEquals(newKey32) && prevEpoch == newEpoch.coerceAtLeast(1)
        if (sameKeyAndEpoch) return
        val cleanId = groupId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith("grp_chain_${cleanId}_") }.forEach { ed.remove(it) }
        val encGk = encryptKeystoreAad(newKey32, "grp_key|$cleanId") ?: return; ed.putString("grp_key_$cleanId", encGk)
        ed.putInt("grp_epoch_$cleanId", newEpoch.coerceAtLeast(1))
        ed.commit()
    }

    fun saveGroupChainState(context: Context, groupId: String, epoch: Int, senderTagHex: String, state: ByteArray): Boolean {
        val cleanId = groupId.trim().uppercase()
        val enc = encryptKeystoreAad(state, "grp_chain|$cleanId|$epoch|$senderTagHex") ?: return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("grp_chain_${cleanId}_${epoch}_$senderTagHex", enc).commit()
    }

    fun loadGroupChainState(context: Context, groupId: String, epoch: Int, senderTagHex: String): ByteArray? {
        val cleanId = groupId.trim().uppercase()
        val b64 = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("grp_chain_${cleanId}_${epoch}_$senderTagHex", null) ?: return null
        val raw = decryptKeystoreAad(b64, "grp_chain|$cleanId|$epoch|$senderTagHex") ?: return null; return raw
    }

    fun removeGroup(context: Context, groupId: String): Map<String, String> {
        val cleanId = groupId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = getAllGroups(context).toMutableMap()
        map.remove(cleanId)
        EncryptedMetadataStore.putStringMap(prefs, "saved_groups", map)
        val ed = prefs.edit().remove("grp_key_$cleanId").remove("grp_epoch_$cleanId")
        prefs.all.keys.filter { it.startsWith("grp_chain_${cleanId}_") }.forEach { ed.remove(it) }
        ed.apply()
        return map
    }

    fun isAppLockEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("app_lock_pin_hash", null) != null

    fun setAppLockPin(context: Context, pin: String?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (pin.isNullOrBlank()) {
            prefs.edit().remove("app_lock_pin_hash").commit()
        } else {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 100_000, 256)
            val dk = try { javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
            val raw = "pbkdf2:" + Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(dk, Base64.NO_WRAP)
            dk.fill(0)
            val wrapped = encryptKeystoreAad(raw.toByteArray(Charsets.UTF_8), "app_lock_pin") ?: return
            prefs.edit().putString("app_lock_pin_hash", wrapped).commit()
        }
    }

    fun verifyAppLockPin(context: Context, pin: String): Boolean {
        if (getPinLockoutRemainingMs(context) > 0L) return false
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("app_lock_pin_hash", null) ?: return true
        val decoded = if (stored.startsWith("enc:")) {
            decryptKeystoreAad(stored, "app_lock_pin")?.toString(Charsets.UTF_8) ?: return false
        } else stored
        if (decoded.startsWith("pbkdf2:")) {
            val p = decoded.split(":")
            if (p.size != 3) return false
            val salt = Base64.decode(p[1], Base64.NO_WRAP)
            val expected = Base64.decode(p[2], Base64.NO_WRAP)
            val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 100_000, 256)
            val actual = try { javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
            val ok = MessageDigest.isEqual(expected, actual)
            actual.fill(0)
            if (ok && !stored.startsWith("enc:")) setAppLockPin(context, pin)
            return ok
        }
        // Legacy unsalted SHA-256 PIN path removed in v6.0.0
        return false
    }

    private fun currentBootCount(context: Context): Int =
        runCatching { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0) }.getOrDefault(0)

    private fun loadPinLockState(context: Context): Triple<Int, Long, Int> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enc = prefs.getString("pin_lock_state_enc", null)
        if (enc != null) {
            val plain = decryptKeystoreAad(enc, "farlo_pin_lock_v61")?.toString(Charsets.UTF_8)
            val p = plain?.split("|")
            if (p != null && p.size == 3) {
                return Triple(p[0].toIntOrNull() ?: 0, p[1].toLongOrNull() ?: 0L, p[2].toIntOrNull() ?: -1)
            }
            val penaltyUntil = android.os.SystemClock.elapsedRealtime() + 30_000L
            return Triple(5, penaltyUntil, currentBootCount(context))
        }
        val legTries = prefs.getInt("pin_fail_count", 0)
        val legUntil = prefs.getLong("pin_lock_until_elapsed", 0L)
        val legBoot = prefs.getInt("pin_lock_boot_count", -1)
        if (legTries > 0 || legUntil > 0L) savePinLockState(context, legTries, legUntil, legBoot)
        return Triple(legTries, legUntil, legBoot)
    }

    private fun savePinLockState(context: Context, tries: Int, untilElapsed: Long, bootCount: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enc = encryptKeystoreAad("$tries|$untilElapsed|$bootCount".toByteArray(Charsets.UTF_8), "farlo_pin_lock_v61") ?: return
        prefs.edit().putString("pin_lock_state_enc", enc).remove("pin_fail_count").remove("pin_lock_until_elapsed").remove("pin_lock_boot_count").remove("pin_lock_until_ms").commit()
    }

    fun getPinLockoutRemainingMs(context: Context): Long {
        val (tries, untilElapsed, savedBoot) = loadPinLockState(context)
        if (untilElapsed <= 0L) return 0L
        val curBoot = currentBootCount(context)
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        if (savedBoot != curBoot || nowElapsed < 0L) {
            if (tries >= 5) {
                val penalty = ((1L shl ((tries - 5).coerceAtMost(9))) * 5_000L).coerceAtMost(1_800_000L)
                savePinLockState(context, tries, nowElapsed + penalty, curBoot)
                return penalty
            }
            return 0L
        }
        return (untilElapsed - nowElapsed).coerceAtLeast(0L)
    }

    fun recordPinFailure(context: Context): Long {
        val prev = loadPinLockState(context)
        val tries = prev.first + 1
        val delayMs = if (tries >= 5) ((1L shl ((tries - 5).coerceAtMost(9))) * 5_000L).coerceAtMost(1_800_000L) else 0L
        val until = if (delayMs > 0L) android.os.SystemClock.elapsedRealtime() + delayMs else 0L
        savePinLockState(context, tries, until, if (delayMs > 0L) currentBootCount(context) else -1)
        return delayMs
    }

    fun resetPinFailures(context: Context) {
        savePinLockState(context, 0, 0L, -1)
    }

    fun isTurnRelayOnly(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("turn_relay_only", false)

    fun setTurnRelayOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("turn_relay_only", enabled).apply()
    }

    fun setTurnServerConfig(context: Context, url: String, user: String, pass: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty() || (!cleanUrl.startsWith("turn:", true) && !cleanUrl.startsWith("turns:", true))) {
            prefs.edit().remove("turn_server_cfg").apply()
            return
        }
        val payload = "$cleanUrl\n${user.trim()}\n$pass"
        val enc = encryptKeystoreAad(payload.toByteArray(Charsets.UTF_8), "turn_cfg") ?: return
        prefs.edit().putString("turn_server_cfg", enc).apply()
    }

    fun getTurnServerConfig(context: Context): Triple<String, String, String>? {
        val enc = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("turn_server_cfg", null) ?: return null
        val raw = decryptKeystoreAad(enc, "turn_cfg")?.toString(Charsets.UTF_8) ?: return null
        val p = raw.split("\n", limit = 3)
        if (p.size < 3 || p[0].isBlank()) return null
        return Triple(p[0], p[1], p[2])
    }

    fun isTorProxyEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("tor_proxy_enabled", false)

    fun setTorProxyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("tor_proxy_enabled", enabled).apply()
    }

    fun isOnlineRelayEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("online_relay_enabled", true)

    fun setOnlineRelayEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("online_relay_enabled", enabled).apply()
    }

    fun getRelayServerUrl(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("relay_server_url", "https://ntfy.sh") ?: "https://ntfy.sh"

    fun setRelayServerUrl(context: Context, url: String) {
        val raw = url.trim().trimEnd('/'); val clean = if (raw.startsWith("https://", true)) raw else "https://ntfy.sh"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("relay_server_url", clean).apply()
    }

    fun verifyAndAdvancePatchVersion(context: Context, incomingVersion: Long): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getLong(KEY_ANTI_ROLLBACK, 310L)
        if (incomingVersion <= current) return false
        prefs.edit().putLong(KEY_ANTI_ROLLBACK, incomingVersion).apply()
        return true
    }

    private const val PQ_KEY_ALIAS = "farlo_pq_state_aes_v1"
    @Volatile private var cachedPqKey: javax.crypto.SecretKey? = null

    private fun getOrCreatePqAesKey(): javax.crypto.SecretKey {
        cachedPqKey?.let { return it }
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(PQ_KEY_ALIAS, null) as? javax.crypto.SecretKey)?.let { cachedPqKey = it; return it }
        val kg = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = android.security.keystore.KeyGenParameterSpec.Builder(
            PQ_KEY_ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                builder.setIsStrongBoxBacked(true)
                kg.init(builder.build())
                return kg.generateKey().also { cachedPqKey = it }
            } catch (_: Exception) { builder.setIsStrongBoxBacked(false) }
        }
        kg.init(builder.build())
        return kg.generateKey().also { cachedPqKey = it }
    }

    @Synchronized
    internal fun encryptKeystoreAad(plain: ByteArray, aad: String): String? = runCatching {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, getOrCreatePqAesKey())
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        val blob = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, blob, 0, iv.size)
        System.arraycopy(ct, 0, blob, iv.size, ct.size)
        "enc:" + Base64.encodeToString(blob, Base64.NO_WRAP)
    }.getOrNull()

    @Synchronized
    fun migrateLegacyStorageToAad(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean("pq_aad_migrated_v5111", false)) return
        val ed = prefs.edit()
        prefs.all.forEach { (k, v) ->
            val s = v as? String ?: return@forEach
            if (!s.startsWith("enc:")) {
                if (k.startsWith("grp_key_")) {
                    val cleanId = k.removePrefix("grp_key_").trim().uppercase()
                    val raw = runCatching { Base64.decode(s, Base64.NO_WRAP) }.getOrNull()?.takeIf { it.size == 32 }
                    if (raw != null) encryptKeystoreAad(raw, "grp_key|$cleanId")?.let { ed.putString(k, it) }
                } else if (k.startsWith("grp_chain_")) {
                    val parts = k.removePrefix("grp_chain_").split("_", limit = 3)
                    if (parts.size == 3) {
                        val raw = runCatching { Base64.decode(s, Base64.NO_WRAP) }.getOrNull()
                        if (raw != null) encryptKeystoreAad(raw, "grp_chain|${parts[0]}|${parts[1]}|${parts[2]}")?.let { ed.putString(k, it) }
                    }
                }
            }
        }
        val pqPrefs = context.getSharedPreferences("farlo_pq_sessions_v3", Context.MODE_PRIVATE)
        val pqKey = runCatching { getOrCreatePqAesKey() }.getOrNull()
        if (pqKey != null) {
            val pqEd = pqPrefs.edit()
            pqPrefs.all.forEach { (tag, v) ->
                val b64 = v as? String ?: return@forEach
                if (!b64.startsWith("aad1:")) {
                    runCatching {
                        val blob = Base64.decode(b64, Base64.NO_WRAP)
                        if (blob.size > 28) {
                            val dec = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                            dec.init(javax.crypto.Cipher.DECRYPT_MODE, pqKey, javax.crypto.spec.GCMParameterSpec(128, blob, 0, 12))
                            val pt = dec.doFinal(blob, 12, blob.size - 12)
                            val enc = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                            enc.init(javax.crypto.Cipher.ENCRYPT_MODE, pqKey)
                            enc.updateAAD("pq_sess|$tag".toByteArray(Charsets.UTF_8))
                            val iv = enc.iv
                            val ct = enc.doFinal(pt)
                            val newBlob = ByteArray(iv.size + ct.size)
                            System.arraycopy(iv, 0, newBlob, 0, iv.size)
                            System.arraycopy(ct, 0, newBlob, iv.size, ct.size)
                            pqEd.putString(tag, "aad1:" + Base64.encodeToString(newBlob, Base64.NO_WRAP))
                        }
                    }
                }
            }
            pqEd.commit()
        }
        ed.putBoolean("pq_aad_migrated_v5111", true).commit()
    }

    internal fun decryptKeystoreAad(stored: String, aad: String): ByteArray? = runCatching {
        if (!stored.startsWith("enc:")) return@runCatching null
        val blob = Base64.decode(stored.removePrefix("enc:"), Base64.NO_WRAP)
        if (blob.size <= 28) return@runCatching null
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, getOrCreatePqAesKey(), javax.crypto.spec.GCMParameterSpec(128, blob, 0, 12))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        cipher.doFinal(blob, 12, blob.size - 12)
    }.getOrNull()

    @Synchronized
    fun savePqSessionState(context: Context, peerTag: String, stateBytes: ByteArray): Boolean {
        return runCatching {
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, getOrCreatePqAesKey())
            cipher.updateAAD("pq_sess|$peerTag".toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            val ct = cipher.doFinal(stateBytes)
            val blob = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, blob, 0, iv.size)
            System.arraycopy(ct, 0, blob, iv.size, ct.size)
            val prefs = context.getSharedPreferences("farlo_pq_sessions_v3", Context.MODE_PRIVATE)
            prefs.edit().putString(peerTag, "aad1:" + Base64.encodeToString(blob, Base64.NO_WRAP)).commit()
        }.getOrDefault(false)
    }

    @Synchronized
    fun loadAllPqSessionStates(context: Context): Map<String, ByteArray> {
        migrateLegacyStorageToAad(context)
        val out = mutableMapOf<String, ByteArray>()
        val prefs = context.getSharedPreferences("farlo_pq_sessions_v3", Context.MODE_PRIVATE)
        val key = runCatching { getOrCreatePqAesKey() }.getOrNull() ?: return out
        prefs.all.forEach { (tag, v) ->
            val b64 = v as? String ?: return@forEach
            if (!b64.startsWith("aad1:")) return@forEach
            runCatching {
                val blob = Base64.decode(b64.removePrefix("aad1:"), Base64.NO_WRAP)
                if (blob.size > 28) {
                    val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, blob, 0, 12))
                    cipher.updateAAD("pq_sess|$tag".toByteArray(Charsets.UTF_8))
                    out[tag] = cipher.doFinal(blob, 12, blob.size - 12)
                }
            }
        }
        return out
    }

    fun deriveIdV5(edPub: ByteArray, xPub: ByteArray): String? {
        if (edPub.size != 32 || xPub.size != 32) return null
        return com.desertcomm.core.NativeBridgeV3.deriveIdV5(edPub, xPub)
    }

    @Synchronized
    fun savePeerKeysV5(context: Context, peerId: String, xPub: ByteArray, edPub: ByteArray): Boolean {
        if (xPub.size != 32 || edPub.size != 32) return false
        val normId = peerId.trim().uppercase()
        if (!Regex("^DC-[0-9A-F]{32}$").matches(normId)) return false
        val expected = deriveIdV5(edPub, xPub) ?: return false
        if (expected != normId) return false
        val exX = getPeerPublicKey(context, normId)
        if (exX != null && !exX.contentEquals(xPub)) return false
        val edPrefs = context.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE)
        val edB64 = Base64.encodeToString(edPub, Base64.NO_WRAP)
        val exEd = edPrefs.getString(normId, null)
        if (exEd != null && exEd != edB64) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val okX = if (exX == null) prefs.edit().putString("pub_$normId", Base64.encodeToString(xPub, Base64.NO_WRAP)).commit() else true
        val okEd = if (exEd == null) edPrefs.edit().putString(normId, edB64).commit() else true
        return okX && okEd
    }

    fun getPeerEdKey(context: Context, peerId: String): ByteArray? {
        val normId = peerId.trim().uppercase()
        val b64 = context.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE).getString(normId, null) ?: return null
        return runCatching { Base64.decode(b64, Base64.NO_WRAP) }.getOrNull()?.takeIf { it.size == 32 }
    }

    fun savePendingPqKeys(context: Context, peerId: String, dk: ByteArray, ratchetPriv: ByteArray): Boolean {
        val normId = peerId.trim().uppercase()
        val payload = "${System.currentTimeMillis()}|${Base64.encodeToString(dk, Base64.NO_WRAP)}|${Base64.encodeToString(ratchetPriv, Base64.NO_WRAP)}"
        val wrapped = encryptKeystoreAad(payload.toByteArray(Charsets.UTF_8), "pq_pending|$normId") ?: return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("pq_pending_$normId", wrapped).commit()
    }

    fun loadPendingPqKeys(context: Context, peerId: String): Pair<ByteArray, ByteArray>? {
        val normId = peerId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val wrapped = prefs.getString("pq_pending_$normId", null) ?: return null
        val plain = decryptKeystoreAad(wrapped, "pq_pending|$normId")?.toString(Charsets.UTF_8) ?: return null
        val parts = plain.split("|", limit = 3)
        if (parts.size != 3) return null
        val ts = parts[0].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - ts > 86_400_000L) { prefs.edit().remove("pq_pending_$normId").apply(); return null }
        val dk = runCatching { Base64.decode(parts[1], Base64.NO_WRAP) }.getOrNull() ?: return null
        val rp = runCatching { Base64.decode(parts[2], Base64.NO_WRAP) }.getOrNull()?.takeIf { it.size == 32 } ?: return null
        return dk to rp
    }

    fun clearPendingPqKeys(context: Context, peerId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove("pq_pending_${peerId.trim().uppercase()}").apply()
    }

    fun clearPqSessionState(context: Context, destTag: String) {
        context.getSharedPreferences("farlo_pq_sessions_v3", Context.MODE_PRIVATE)
            .edit().remove(destTag).commit()
    }

    fun createBiometricCryptoObject(): android.hardware.biometrics.BiometricPrompt.CryptoObject? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val alias = "farlo_bio_unlock_v1"
        return try {
            val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = (ks.getKey(alias, null) as? javax.crypto.SecretKey) ?: run {
                val kg = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                val b = android.security.keystore.KeyGenParameterSpec.Builder(
                    alias, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true)
                kg.init(b.build()); kg.generateKey()
            }
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
            android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher)
        } catch (_: android.security.keystore.KeyPermanentlyInvalidatedException) {
            runCatching { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) } }
            null
        } catch (_: Exception) {
            null
        }
    }
}
