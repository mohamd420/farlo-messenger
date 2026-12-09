package com.desertcomm.security

import android.content.Context
import android.util.Base64
import java.math.BigInteger
import java.security.MessageDigest

data class SafetyNumberInfo(
    val formattedDigits: String,
    val hasPeerPublicKey: Boolean,
    val isVerified: Boolean
)

object SafetyNumberHelper {
    private const val PREFS_NAME = "desertcomm_secure_prefs"
    private const val KEY_VERIFIED = "verified_peers_v1"

    private fun currentRawFingerprint(context: Context, myId: String, peerId: String): Pair<String, Boolean> {
        val cleanPeer = peerId.trim().uppercase()
        if (cleanPeer.startsWith("GRP-")) {
            val gKey = HardwareKeystore.getGroupKey(context, cleanPeer)
            val epoch = HardwareKeystore.getGroupEpoch(context, cleanPeer)
            val md = MessageDigest.getInstance("SHA-256")
            md.update("farlo-v5-group-safety|$cleanPeer|$epoch|".toByteArray(Charsets.UTF_8))
            if (gKey != null) md.update(gKey)
            var digest = md.digest()
            repeat(50) { digest = MessageDigest.getInstance("SHA-256").digest(digest) }
            val big = BigInteger(1, digest).toString().padStart(30, '0').take(30)
            return big.chunked(5).joinToString("  ") to (gKey != null)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val myPubB64 = prefs.getString("static_pub_b64", null)
        val myEdB64 = prefs.getString("static_ed_pub_b64", null)
        val edPrefs = context.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE)
        val peerEdB64 = edPrefs.getString(cleanPeer, null)
        val peerPubB64 = prefs.getString("pub_$cleanPeer", null)

        val myBytes = myPubB64?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            ?: myId.uppercase().toByteArray(Charsets.UTF_8)
        val peerBytes = peerPubB64?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            ?: cleanPeer.toByteArray(Charsets.UTF_8)

        val a = "${myId.uppercase()}|" to myBytes
        val b = "$cleanPeer|" to peerBytes
        val ordered = if (a.first <= b.first) listOf(a, b) else listOf(b, a)

        val md = MessageDigest.getInstance("SHA-256")
        ordered.forEach { (idStr, keyBytes) ->
            md.update(idStr.toByteArray(Charsets.UTF_8))
            md.update(keyBytes)
            val edBytes = if (idStr.startsWith(myId.uppercase())) myEdB64?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } else peerEdB64?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            if (edBytes != null) md.update(edBytes)
        }
        var digest = md.digest()
        repeat(50) { digest = MessageDigest.getInstance("SHA-256").digest(digest) }
        val big = BigInteger(1, digest).toString().padStart(30, '0').take(30)
        return big.chunked(5).joinToString("  ") to (peerPubB64 != null)
    }

    private fun getVerifiedFpMap(context: Context): MutableMap<String, String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = EncryptedMetadataStore.getStringMap(prefs, "verified_fp_map").toMutableMap()
        val ed = prefs.edit()
        var migrated = false
        prefs.all.forEach { (k, v) ->
            if (k.startsWith("verified_fp_") && v is String && v.isNotBlank()) {
                map[k.removePrefix("verified_fp_").uppercase()] = v
                ed.remove(k)
                migrated = true
            }
        }
        if (prefs.contains(KEY_VERIFIED)) { ed.remove(KEY_VERIFIED); migrated = true }
        if (migrated) { EncryptedMetadataStore.putStringMap(prefs, "verified_fp_map", map); ed.apply() }
        return map
    }

    fun isPeerVerified(context: Context, peerId: String): Boolean {
        val key = peerId.trim().uppercase()
        val storedFp = getVerifiedFpMap(context)[key] ?: return false
        val myId = com.desertcomm.core.ChatRepository.myId.value
        val (curFp, _) = currentRawFingerprint(context, myId, key)
        return storedFp == curFp
    }

    fun setPeerVerified(context: Context, peerId: String, verified: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = peerId.trim().uppercase()
        val map = getVerifiedFpMap(context)
        if (verified) {
            val myId = com.desertcomm.core.ChatRepository.myId.value
            val (curFp, _) = currentRawFingerprint(context, myId, key)
            map[key] = curFp
        } else {
            map.remove(key)
        }
        EncryptedMetadataStore.putStringMap(prefs, "verified_fp_map", map)
    }

    fun compute(context: Context, myId: String, peerId: String): SafetyNumberInfo {
        val cleanPeer = peerId.trim().uppercase()
        val (grouped, hasKey) = currentRawFingerprint(context, myId, cleanPeer)
        val storedFp = getVerifiedFpMap(context)[cleanPeer]
        val verifiedNow = storedFp != null && storedFp == grouped
        return SafetyNumberInfo(
            formattedDigits = grouped,
            hasPeerPublicKey = hasKey,
            isVerified = verifiedNow
        )
    }
}