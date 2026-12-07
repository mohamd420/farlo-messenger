package com.desertcomm.core

import android.content.Context
import com.desertcomm.p2p.NostrCrypto
import java.security.SecureRandom
import java.util.Base64

object EnvelopeCodec {
    private val padBuckets = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536)
    private val rng = SecureRandom()

    fun padEnvelopePayload(s: String): String {
        val target = padBuckets.firstOrNull { it > s.length + 12 } ?: return s
        val padLen = target - s.length - 12
        val rawPad = ByteArray((padLen * 3 / 4) + 3).also { rng.nextBytes(it) }
        val pad = Base64.getEncoder().encodeToString(rawPad).take(padLen)
        return "PAD|${s.length}|$s$pad"
    }

    fun unpadEnvelopePayload(s: String): String {
        if (!s.startsWith("PAD|")) return s
        val p = s.split("|", limit = 3)
        val len = p.getOrNull(1)?.toIntOrNull() ?: return s
        val rest = p.getOrNull(2) ?: return s
        return if (len >= 0 && rest.length >= len) rest.substring(0, len) else s
    }

    fun unwrapMediaPayload(raw: String): String {
        var s = raw
        val nl = s.indexOf(":\n")
        if (nl in 1..64) s = s.substring(nl + 2)
        if (s.startsWith("EXP|")) {
            val p = s.split("|", limit = 3)
            if (p.size == 3) s = p[2]
        }
        return s
    }

    fun computeExpiryMs(raw: String, nowMs: Long = System.currentTimeMillis()): Long {
        val s = if (raw.indexOf(":\n") in 1..64) raw.substring(raw.indexOf(":\n") + 2) else raw
        if (!s.startsWith("EXP|")) return 0L
        val sec = s.split("|", limit = 3).getOrNull(1)?.toIntOrNull() ?: return 0L
        return if (sec in 5..86400) nowMs + sec * 1000L else 0L
    }

    fun blindDestTag(id: String): String {
        val norm = id.trim().uppercase()
        val hash = NostrCrypto.sha256Hex("SADA-DEST-V3|$norm")
        return hash.take(16).uppercase()
    }

    fun deleteMediaFilesForText(ctx: Context, text: String) {
        val clean = unwrapMediaPayload(text)
        if (clean.startsWith("HDIMG|") || clean.startsWith("HDVOICE|") || clean.startsWith("VIDEO|") || clean.startsWith("FILE|")) {
            val parts = clean.split("|")
            if (parts.size >= 5) {
                runCatching { EncryptedMediaTransfer.encryptedVaultFile(ctx, parts[4]).delete() }
                runCatching { EncryptedMediaTransfer.stableCacheFile(ctx, parts[4], parts[1]).delete() }
            }
        }
    }
}
