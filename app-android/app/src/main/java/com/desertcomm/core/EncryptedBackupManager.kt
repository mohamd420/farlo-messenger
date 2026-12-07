package com.desertcomm.core

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.desertcomm.security.HardwareKeystore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object EncryptedBackupManager {
    private const val MAGIC = "SADA_BK2|"
    private const val PREFS_NAME = "desertcomm_secure_prefs"

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    fun exportEncryptedBackup(context: Context, password: String): Result<String> = runCatching {
        if (password.length < 8) error("كلمة المرور يجب أن تكون 8 أحرف على الأقل")
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bundle = JSONObject()

        val strMap = JSONObject()
        val setMap = JSONObject()
        val boolMap = JSONObject()
        val intMap = JSONObject()
        val skipKeys = setOf(
            "wrapped_dtn_key", "wrapped_dtn_iv", "wrapped_static_priv", "wrapped_static_iv",
            "wrapped_static_pub", "static_pub_b64", "static_ed_pub_b64",
            "app_lock_pin_hash", "pin_fail_count", "pin_lock_until_ms",
            "pin_lock_until_elapsed", "pin_lock_boot_count", "pq_aad_migrated_v5111", "turn_server_cfg"
        )

        prefs.all.forEach { (k, v) ->
            if (k in skipKeys) return@forEach
            when (v) {
                is String -> {
                    if (k.startsWith("grp_chain_") || k.startsWith("pq_pending_") || k.startsWith("enc_meta_")) return@forEach
                    if (k.startsWith("grp_key_")) {
                        val gid = k.removePrefix("grp_key_")
                        HardwareKeystore.getGroupKey(context, gid)?.let { rawGk ->
                            strMap.put(k, Base64.encodeToString(rawGk, Base64.NO_WRAP))
                        }
                    } else {
                        strMap.put(k, v)
                    }
                }
                is Boolean -> boolMap.put(k, v)
                is Int -> if (k.startsWith("grp_epoch_")) intMap.put(k, v)
                is Set<*> -> {
                    val arr = JSONArray()
                    v.forEach { item -> if (item is String) arr.put(item) }
                    setMap.put(k, arr)
                }
            }
        }
        val decPeers = HardwareKeystore.getSavedPeerIds(context)
        if (decPeers.isNotEmpty()) { val a = JSONArray(); decPeers.forEach { a.put(it) }; setMap.put("saved_peer_ids", a) }
        val decBlocked = HardwareKeystore.getBlockedPeers(context)
        if (decBlocked.isNotEmpty()) { val a = JSONArray(); decBlocked.forEach { a.put(it) }; setMap.put("blocked_peers", a) }
        val decNicks = HardwareKeystore.getAllNicknames(context)
        if (decNicks.isNotEmpty()) { val a = JSONArray(); decNicks.forEach { (k, v) -> a.put("$k=$v") }; setMap.put("peer_nicknames", a) }
        val decGroups = HardwareKeystore.getAllGroups(context)
        if (decGroups.isNotEmpty()) { val a = JSONArray(); decGroups.forEach { (k, v) -> a.put("$k=$v") }; setMap.put("saved_groups", a) }
        val decHidden = HardwareKeystore.getHiddenChats(context)
        if (decHidden.isNotEmpty()) { val a = JSONArray(); decHidden.forEach { a.put(it) }; setMap.put("hidden_chats_v1", a) }
        val decName = HardwareKeystore.getMyDisplayName(context)
        if (decName.isNotEmpty()) strMap.put("my_display_name", decName)
        val decBio = HardwareKeystore.getMyBio(context)
        if (decBio.isNotEmpty()) strMap.put("my_profile_bio", decBio)
        bundle.put("strings", strMap)
        bundle.put("sets", setMap)
        bundle.put("booleans", boolMap)
        bundle.put("ints", intMap)
        val rosterMap = JSONObject()
        GroupAdminManager.exportAllRostersJson(context).forEach { (gid, rj) -> rosterMap.put(gid, rj) }
        bundle.put("grp_rosters", rosterMap)
        val edPinsMap = JSONObject()
        context.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE).all.forEach { (ek, ev) -> if (ek.startsWith("DC-") && ev is String) edPinsMap.put(ek, ev) }
        bundle.put("ed_pins", edPinsMap)

        val history = HardwareKeystore.loadEncryptedHistory(context)
        if (history != null) {
            bundle.put("chat_history_json", history)
        }

        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = try {
            NativeBridgeV3.sealDtnBody(key, bundle.toString().toByteArray(Charsets.UTF_8))
                ?: error("فشل تشفير النسخة الاحتياطية")
        } finally { key.fill(0) }

        val payload = MAGIC +
            Base64.encodeToString(salt, Base64.NO_WRAP) + "|" +
            Base64.encodeToString(cipher, Base64.NO_WRAP)

        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val fileName = "Sada_Backup_$stamp.sadaenc"
        val tmp = File(context.cacheDir, fileName)
        try { tmp.writeText(payload, Charsets.UTF_8); MediaActionsHelper.saveToDownloads(context, tmp, fileName) } finally { runCatching { tmp.delete() } }
        fileName
    }

    fun restoreEncryptedBackup(context: Context, uri: Uri, password: String): Result<Int> = runCatching {
        if (password.length < 8) error("أدخل كلمة مرور النسخة الاحتياطية")
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { ins ->
            val maxBytes = 25 * 1024 * 1024
            val baos = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            var total = 0
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) error("ملف النسخة الاحتياطية أكبر من الحد المسموح (25MB)")
                baos.write(buf, 0, n)
            }
            baos.toByteArray()
        } ?: error("تعذر قراءة الملف")
        val raw = rawBytes.toString(Charsets.UTF_8)
        if (!raw.startsWith(MAGIC)) error("هذا الملف ليس نسخة احتياطية صالحة لتطبيق فارلو")
        val parts = raw.removePrefix(MAGIC).split("|", limit = 2)
        if (parts.size != 2) error("ملف النسخة الاحتياطية تالف")

        val salt = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipher = Base64.decode(parts[1], Base64.NO_WRAP)
        val key = deriveKey(password, salt)
        val plain = try {
            NativeBridgeV3.openDtnBody(key, cipher)
                ?: error("كلمة المرور خاطئة أو الملف تالف")
        } finally { key.fill(0) }

        val bundle = JSONObject(String(plain, Charsets.UTF_8))
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        var restoredItems = 0
        val newlyImportedGroupIds = mutableSetOf<String>()

        val allowedStrings = setOf("my_display_name", "app_lang_override", "app_language_code", "my_profile_bio")
        val allowedBooleans = setOf("ui_dark_mode", "notif_muted", "online_relay_enabled", "tor_proxy_enabled", "screen_security_enabled")
        val allowedSets = setOf("saved_peer_ids", "saved_groups", "peer_nicknames", "blocked_peers", "hidden_chats_v1")
        fun isAllowedStrKey(k: String): Boolean = allowedStrings.contains(k) || k.startsWith("pub_DC-") || k.startsWith("grp_key_GRP-")

        bundle.optJSONObject("strings")?.let { obj ->
            obj.keys().forEach { k ->
                val v = obj.optString(k, "")
                if (!isAllowedStrKey(k) || v.length > 16384) return@forEach
                val prefsNow = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                when {
                    k.startsWith("pub_DC-") -> {
                        val idPart = k.removePrefix("pub_")
                        val pkBytes = runCatching { Base64.decode(v, Base64.NO_WRAP) }.getOrNull()
                        val edB64 = bundle.optJSONObject("ed_pins")?.optString(idPart, "") ?: ""
                        val edBytes = runCatching { Base64.decode(edB64, Base64.NO_WRAP) }.getOrNull()
                        val derived = if (pkBytes != null && pkBytes.size == 32 && edBytes != null && edBytes.size == 32) HardwareKeystore.deriveIdV5(edBytes, pkBytes) else null
                        if (Regex("^DC-[0-9A-F]{32}$").matches(idPart) && derived != null && derived.equals(idPart, ignoreCase = true) && prefsNow.getString(k, null) == null) {
                            HardwareKeystore.savePeerKeysV5(context, idPart, pkBytes!!, edBytes!!)
                            restoredItems++
                        }
                    }
                    k.startsWith("grp_key_GRP-") -> {
                        val gid = k.removePrefix("grp_key_").trim().uppercase()
                        val gkBytes = runCatching { Base64.decode(v, Base64.NO_WRAP) }.getOrNull()
                        val rj = bundle.optJSONObject("grp_rosters")?.optString(gid, "") ?: ""
                        val roster = if (rj.length in 10..65536) GroupAdminManager.fromJson(rj) else null
                        if (Regex("^GRP-[A-Z0-9]{8,32}$").matches(gid) && gkBytes != null && gkBytes.size == 32 && HardwareKeystore.getGroupKey(context, gid) == null && roster != null && roster.groupId.equals(gid, ignoreCase = true) && GroupAdminManager.verifyRoster(context, roster, expectedKeyHashB64 = GroupAdminManager.sha256B64(gkBytes))) {
                            HardwareKeystore.saveGroup(context, gid, roster.name, gkBytes); newlyImportedGroupIds.add(gid)
                            restoredItems++
                        }
                    }
                    else -> { editor.putString(k, v); restoredItems++ }
                }
            }
        }
        bundle.optJSONObject("booleans")?.let { obj ->
            obj.keys().forEach { k ->
                if (allowedBooleans.contains(k)) { editor.putBoolean(k, obj.getBoolean(k)); restoredItems++ }
            }
        }
        // F-01 & F-02: Never restore standalone unauthenticated grp_epoch; derive epoch atomically from verified signed roster bound to local group key & existing admin
        bundle.optJSONObject("grp_rosters")?.let { obj ->
            obj.keys().forEach { rawGid ->
                val gid = rawGid.trim().uppercase()
                val rj = obj.optString(rawGid, "")
                if (Regex("^GRP-[A-Z0-9]{8,32}$").matches(gid) && rj.length in 10..65536) {
                    val roster = GroupAdminManager.fromJson(rj)
                    val localKey = HardwareKeystore.getGroupKey(context, gid)
                    val existing = GroupAdminManager.loadRoster(context, gid)
                    if (existing == null && !newlyImportedGroupIds.contains(gid)) return@forEach
                    val expectedAdmin = existing?.adminId
                    val epochValid = roster != null && roster.epoch in 1..1_000_000 && (existing == null || roster.epoch >= existing.epoch)
                    if (roster != null && localKey != null && epochValid && roster.groupId.equals(gid, ignoreCase = true) &&
                        GroupAdminManager.verifyRoster(context, roster, expectedAdminId = expectedAdmin, expectedKeyHashB64 = GroupAdminManager.sha256B64(localKey))
                    ) {
                        if (GroupAdminManager.saveRoster(context, roster)) {
                            HardwareKeystore.rotateGroupKey(context, gid, localKey, roster.epoch)
                            restoredItems++
                        }
                    }
                }
            }
        }
        val encPrefs = context.getSharedPreferences("desertcomm_secure_prefs", Context.MODE_PRIVATE)
        bundle.optJSONObject("strings")?.optString("my_display_name", "")?.takeIf { it.isNotBlank() }?.let {
            HardwareKeystore.setMyDisplayName(context, it)
            editor.remove("my_display_name")
        }
        bundle.optJSONObject("strings")?.optString("my_profile_bio", "")?.takeIf { it.isNotBlank() }?.let {
            HardwareKeystore.setMyBio(context, it)
            editor.remove("my_profile_bio")
        }
        bundle.optJSONObject("sets")?.let { obj ->
            obj.keys().forEach { k ->
                if (allowedSets.contains(k)) {
                    val arr = obj.getJSONArray(k)
                    val incoming = mutableSetOf<String>()
                    val cap = arr.length().coerceAtMost(500)
                    for (i in 0 until cap) incoming.add(arr.getString(i).take(512))
                    when (k) {
                        "saved_peer_ids" -> {
                            val merged = HardwareKeystore.getSavedPeerIds(context).toMutableSet().apply { addAll(incoming.map { it.trim().uppercase() }.filter { it.startsWith("DC-") }) }
                            com.desertcomm.security.EncryptedMetadataStore.putStringSet(encPrefs, "saved_peer_ids", merged)
                        }
                        "hidden_chats_v1" -> {
                            val merged = HardwareKeystore.getHiddenChats(context).toMutableSet().apply { addAll(incoming.map { it.trim().uppercase() }) }
                            com.desertcomm.security.EncryptedMetadataStore.putStringSet(encPrefs, "hidden_chats_v1", merged)
                        }
                        "blocked_peers" -> {
                            val merged = HardwareKeystore.getBlockedPeers(context).toMutableSet().apply { addAll(incoming.map { it.trim().uppercase() }) }
                            com.desertcomm.security.EncryptedMetadataStore.putStringSet(encPrefs, "blocked_peers", merged)
                        }
                        "peer_nicknames" -> {
                            val merged = HardwareKeystore.getAllNicknames(context).toMutableMap()
                            incoming.forEach { e -> val idx = e.indexOf('=') ; if (idx > 0) merged[e.substring(0, idx).trim().uppercase()] = e.substring(idx + 1).trim() }
                            com.desertcomm.security.EncryptedMetadataStore.putStringMap(encPrefs, "peer_nicknames", merged)
                        }
                        "saved_groups" -> {
                            val merged = HardwareKeystore.getAllGroups(context).toMutableMap()
                            incoming.forEach { e -> val idx = e.indexOf('=') ; if (idx > 0) { val gid = e.substring(0, idx).trim().uppercase(); if (HardwareKeystore.getGroupKey(context, gid) != null) merged[gid] = e.substring(idx + 1).trim() } }
                            com.desertcomm.security.EncryptedMetadataStore.putStringMap(encPrefs, "saved_groups", merged)
                        }
                        else -> {
                            val cur = (encPrefs.getStringSet(k, emptySet()) ?: emptySet()).toMutableSet().apply { addAll(incoming) }
                            editor.putStringSet(k, cur)
                        }
                    }
                    restoredItems++
                }
            }
        }
        if (!editor.commit()) error("فشل حفظ إعدادات النسخة الاحتياطية")

        val hist = bundle.optString("chat_history_json", "")
        if (hist.isNotEmpty()) {
            HardwareKeystore.saveEncryptedHistory(context, hist)
            restoredItems++
        }
        restoredItems
    }
}