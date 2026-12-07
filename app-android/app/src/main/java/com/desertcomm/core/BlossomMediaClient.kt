package com.desertcomm.core

import com.desertcomm.p2p.NostrCrypto
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

object BlossomMediaClient {
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyBlobIntegrity(bytes: ByteArray, expectedSha256Hex: String): Boolean {
        val clean = expectedSha256Hex.trim().lowercase()
        if (clean.length != 64 || !clean.all { it in '0'..'9' || it in 'a'..'f' }) return false
        return MessageDigest.isEqual(sha256Hex(bytes).toByteArray(Charsets.US_ASCII), clean.toByteArray(Charsets.US_ASCII))
    }

    fun buildBlossomAuthHeader(blobSha256Hex: String): String {
        val eventJson = NostrCrypto.buildSignedEventJson(blobSha256Hex, "Upload encrypted Farlo blob", kind = 24242)
        val b64 = Base64.getEncoder().encodeToString(eventJson.toByteArray(Charsets.UTF_8))
        return "Nostr $b64"
    }

    fun uploadEncryptedBlob(client: OkHttpClient, serverBaseUrl: String, encryptedBytes: ByteArray): String? = runCatching {
        val base = serverBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://", ignoreCase = true)) return@runCatching null
        val digestHex = sha256Hex(encryptedBytes)
        val auth = buildBlossomAuthHeader(digestHex)
        val req = Request.Builder()
            .url("$base/upload")
            .header("Authorization", auth)
            .header("X-SHA-256", digestHex)
            .put(encryptedBytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val bodyStr = resp.body?.string().orEmpty()
            val url = runCatching { JSONObject(bodyStr).optString("url", "") }.getOrDefault("")
                .ifBlank { "$base/$digestHex" }
            if (url.startsWith("https://", ignoreCase = true)) url else null
        }
    }.getOrNull()
}
