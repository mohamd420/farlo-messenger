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

    fun isPeerVerified(context: Context, peerId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = peerId.trim().uppercase()
        val storedFp = prefs.getString("verified_fp_$key", null)
        if (storedFp != null) {
            val myId = com.desertcomm.core.ChatRepository.myId.value
            val (curFp, _) = currentRawFingerprint(context, myId, key)
            return storedFp == curFp
        }
        val set = prefs.getStringSet(KEY_VERIFIED, emptySet()) ?: emptySet()
        return !key.startsWith("GRP-") && set.contains(key)
    }

    fun setPeerVerified(context: Context, peerId: String, verified: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = (prefs.getStringSet(KEY_VERIFIED, emptySet()) ?: emptySet()).toMutableSet()
        val key = peerId.trim().uppercase()
        val ed = prefs.edit()
        if (verified) {
            set.add(key)
            val myId = com.desertcomm.core.ChatRepository.myId.value
            val (curFp, _) = currentRawFingerprint(context, myId, key)
            ed.putString("verified_fp_$key", curFp)
        } else {
            set.remove(key)
            ed.remove("verified_fp_$key")
        }
        ed.putStringSet(KEY_VERIFIED, set).apply()
    }

    fun compute(context: Context, myId: String, peerId: String): SafetyNumberInfo {
        val cleanPeer = peerId.trim().uppercase()
        val (grouped, hasKey) = currentRawFingerprint(context, myId, cleanPeer)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedFp = prefs.getString("verified_fp_$cleanPeer", null)
        val verifiedNow = if (storedFp != null) storedFp == grouped else isPeerVerified(context, cleanPeer)
        return SafetyNumberInfo(
            formattedDigits = grouped,
            hasPeerPublicKey = hasKey,
            isVerified = verifiedNow
        )
    }
}