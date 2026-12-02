package com.desertcomm.p2p

import java.security.MessageDigest

object NostrCrypto {
    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun buildSignedEventJson(pTagHex: String, content: String, kind: Int = 1059): String {
        val createdAt = System.currentTimeMillis() / 1000L
        return com.desertcomm.core.NativeBridgeV3.buildNostrEventK256(pTagHex, content, createdAt, kind)
            ?: error("Native secp256k1 Nostr signing unavailable")
    }
}