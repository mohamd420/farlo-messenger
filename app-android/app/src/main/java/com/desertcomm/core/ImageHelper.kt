package com.desertcomm.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import com.desertcomm.p2p.NostrCrypto
import java.io.ByteArrayOutputStream

object ImageHelper {
    private const val MAX_DECODE_DIM = 2048
    private const val MAX_DECODE_PIXELS = 36_000_000L
    private val bitmapCache = LruCache<String, Bitmap>(40)

    fun readUriBounded(context: Context, uri: Uri, maxBytes: Int = 25 * 1024 * 1024): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { ins ->
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(16384)
            var total = 0
            while (true) {
                val r = ins.read(chunk)
                if (r <= 0) break
                total += r
                if (total > maxBytes) error("File exceeds size limit")
                buf.write(chunk, 0, r)
            }
            buf.toByteArray()
        }
    }.getOrNull()
    fun decodeSafeBitmap(bytes: ByteArray, maxDim: Int = MAX_DECODE_DIM): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w.toLong() * h.toLong() > MAX_DECODE_PIXELS) return@runCatching null
        var sample = 1
        while (w / sample > maxDim || h / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    fun compressUriToBase64(context: Context, uri: Uri, maxDim: Int = 512, quality: Int = 45): Result<String> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { ins -> val buf = ByteArrayOutputStream(); val chunk = ByteArray(16384); var total = 0; while (true) { val r = ins.read(chunk); if (r <= 0) break; total += r; if (total > 25 * 1024 * 1024) error("Image exceeds 25MB limit"); buf.write(chunk, 0, r) }; buf.toByteArray() } ?: error("Could not open image")
        val original = decodeSafeBitmap(bytes, maxDim = MAX_DECODE_DIM) ?: error("Invalid or oversized image")
        val scale = minOf(1f, maxDim.toFloat() / maxOf(original.width, original.height).coerceAtLeast(1))
        val w = (original.width * scale).toInt().coerceAtLeast(1)
        val h = (original.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(original, w, h, true) else original

        val bos = ByteArrayOutputStream()
        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        scaled.compress(fmt, quality, bos)
        if (scaled !== original) scaled.recycle()
        original.recycle()
        Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    fun decodeBase64ToBitmap(b64: String): Bitmap? {
        val key = NostrCrypto.sha256Hex(b64)
        bitmapCache.get(key)?.let { return it }
        return runCatching {
            val bytes = Base64.decode(b64, Base64.NO_WRAP)
            decodeSafeBitmap(bytes)?.also { bitmapCache.put(key, it) }
        }.getOrNull()
    }
}