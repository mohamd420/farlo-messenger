package com.desertcomm.core

import java.nio.ByteBuffer

object NativeBridge {
    private const val CHUNK_SIZE = 440

    fun safeGenerateSessionKey(): Result<ByteArray> = runCatching {
        NativeBridgeV3.bleGenerateSessionKey()?.takeIf { it.size == 32 }
            ?: error("Invalid BLE ephemeral key from Rust")
    }

    fun safeComputeSharedKey(peerPublicKey: ByteArray): Result<ByteArray> = runCatching {
        require(peerPublicKey.size == 32) { "Peer key must be 32 bytes, got ${peerPublicKey.size}" }
        NativeBridgeV3.bleComputeSharedKey(peerPublicKey)?.takeIf { it.size == 32 }
            ?: error("Null BLE shared key from Rust")
    }

    fun safeComputeSharedKeyFor(myPublicKey: ByteArray, peerPublicKey: ByteArray): Result<ByteArray> = runCatching {
        require(myPublicKey.size == 32 && peerPublicKey.size == 32) { "BLE keys must be 32 bytes" }
        NativeBridgeV3.bleComputeSharedKeyFor(myPublicKey, peerPublicKey)?.takeIf { it.size == 32 }
            ?: error("Null BLE shared key from Rust")
    }

    fun safeSeal(key: ByteArray, plaintext: ByteArray): Result<List<ByteArray>> = runCatching {
        val sealed = NativeBridgeV3.sealDtnBody(key, plaintext) ?: error("Rust sealDtnBody failed")
        val total = ((sealed.size + CHUNK_SIZE - 1) / CHUNK_SIZE).coerceAtLeast(1)
        (0 until total).map { idx ->
            val start = idx * CHUNK_SIZE
            val end = minOf(start + CHUNK_SIZE, sealed.size)
            val sliceLen = end - start
            ByteBuffer.allocate(4 + sliceLen)
                .putShort(total.toShort())
                .putShort(idx.toShort())
                .put(sealed, start, sliceLen)
                .array()
        }
    }

    fun safeOpen(key: ByteArray, packets: List<ByteArray>): Result<ByteArray> = runCatching {
        if (packets.isEmpty()) error("Empty packet list")
        val ordered = packets.map { pkt ->
            require(pkt.size >= 4) { "Truncated frame" }
            val bb = ByteBuffer.wrap(pkt)
            val total = bb.short.toInt() and 0xFFFF
            val idx = bb.short.toInt() and 0xFFFF
            Triple(total, idx, pkt.copyOfRange(4, pkt.size))
        }.sortedBy { it.second }
        val expectedTotal = ordered.first().first
        require(expectedTotal == ordered.size) { "Incomplete frame set" }
        val totalBytes = ordered.sumOf { it.third.size }
        val full = ByteArray(totalBytes)
        var off = 0
        ordered.forEach { (_, _, chunk) ->
            System.arraycopy(chunk, 0, full, off, chunk.size)
            off += chunk.size
        }
        NativeBridgeV3.openDtnBody(key, full) ?: error("Rust openDtnBody failed")
    }
}