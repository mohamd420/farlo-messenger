package com.desertcomm.core

import android.content.Context
import android.util.Base64
import com.desertcomm.BleManager
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.ui.SadaStrings
import java.nio.ByteBuffer
import java.security.MessageDigest

internal object BleHandshakeHandler {
    @Volatile var lastVerifiedBlePeerId: String? = null
    private val seenBleHandshakes = LinkedHashSet<String>()

    fun verifyAndPinSenderKeys(
        appContext: Context,
        sender: String,
        senderPubB64: String,
        sigB64: String?,
        canonical: ByteArray
    ): Boolean {
        if (sigB64 == null) {
            BleManager.setStatus(SadaStrings.tr("⚠️ تم رفض رسالة غير موقّعة من $sender", "⚠️ Rejected unsigned message from $sender"))
            return false
        }
        val sb = runCatching { Base64.decode(sigB64, Base64.NO_WRAP) }.getOrNull()
        val pinnedVk = appContext.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE).getString(sender, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }; if (sb == null || sb.size != 96 || !NativeBridgeV3.verifySenderPayload(pinnedVk ?: sb.copyOfRange(0, 32), sb, canonical)) {
            BleManager.setStatus(SadaStrings.tr("⚠️ تم رفض رسالة مزوّرة التوقيع من $sender", "⚠️ Rejected forged signature from $sender"))
            return false
        }
        val pk = runCatching { Base64.decode(senderPubB64, Base64.NO_WRAP) }.getOrNull()
        if (pk == null || pk.size != 32) {
            BleManager.setStatus(SadaStrings.tr("⚠️ تم رفض مفتاح غير صالح من $sender", "⚠️ Rejected invalid public key from $sender"))
            return false
        }
        val vkBytes = sb.copyOfRange(0, 32)
        val idMismatch = !(sender.startsWith("DC-") && sender.length == 35 && HardwareKeystore.deriveIdV5(vkBytes, pk) == sender)
        if (idMismatch) {
            BleManager.setStatus(SadaStrings.tr("⚠️ تم رفض هوية مزوّرة: $sender", "⚠️ Rejected spoofed ID: $sender"))
            return false
        }
        return synchronized(HardwareKeystore) {
            val existingX25519 = HardwareKeystore.getPeerPublicKey(appContext, sender)
            if (existingX25519 != null && !existingX25519.contentEquals(pk)) {
                BleManager.setStatus(SadaStrings.tr("⚠️ تحذير أمني: تغيّر مفتاح $sender — تحقق من رقم الأمان!", "⚠️ Security Alert: $sender key changed — verify Safety Number!"))
                return@synchronized false
            }
            val edPrefs = appContext.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE)
            val vkB64 = Base64.encodeToString(vkBytes, Base64.NO_WRAP)
            val pinnedEd = edPrefs.getString(sender, null)
            if (pinnedEd != null && pinnedEd != vkB64) {
                BleManager.setStatus(SadaStrings.tr("⚠️ تحذير: تغيّر مفتاح توقيع $sender!", "⚠️ Alert: $sender signing key mismatch!"))
                return@synchronized false
            }
            if (existingX25519 == null || pinnedEd == null) {
                if (!HardwareKeystore.savePeerKeysV5(appContext, sender, pk, vkBytes)) return@synchronized false
            }
            true
        }
    }

    fun deriveBleDirKey(shared: ByteArray, label: String, transcript: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("$label|".toByteArray(Charsets.UTF_8) + shared + transcript)

    fun signBleHandshake(priv: ByteArray?, xPub: ByteArray?, ephPub: ByteArray, peerEph: ByteArray? = null): ByteArray? {
        if (priv == null || xPub == null) return null
        val tsBytes = ByteBuffer.allocate(8).putLong(System.currentTimeMillis()).array()
        val payload = "BLE-HS-V5|".toByteArray(Charsets.UTF_8) + ephPub + xPub + (peerEph ?: ByteArray(0)) + tsBytes
        val sigBlock = NativeBridgeV3.signSenderPayload(priv, payload) ?: return null
        return ephPub + xPub + sigBlock + tsBytes
    }

    fun verifyBleHandshake(ctx: Context, raw: ByteArray, expectedPeerEph: ByteArray? = null): ByteArray? {
        if (raw.size != 168) return null
        val tsBytes = raw.copyOfRange(160, 168)
        if (kotlin.math.abs(System.currentTimeMillis() - ByteBuffer.wrap(tsBytes).long) > 60_000L) return null
        val hsHash = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        synchronized(seenBleHandshakes) {
            if (seenBleHandshakes.contains(hsHash)) return null
        }
        val ephPub = raw.copyOfRange(0, 32)
        val peerXPub = raw.copyOfRange(32, 64)
        val sigBlock = raw.copyOfRange(64, 160)
        val peerEdPub = sigBlock.copyOfRange(0, 32)
        val payload = "BLE-HS-V5|".toByteArray(Charsets.UTF_8) + ephPub + peerXPub + (expectedPeerEph ?: ByteArray(0)) + tsBytes
        if (!NativeBridgeV3.verifySenderPayload(peerEdPub, sigBlock, payload)) return null
        val derivedId = HardwareKeystore.deriveIdV5(peerEdPub, peerXPub) ?: return null
        val expectedPrefix = BleManager.connectedPeerId?.trim()?.uppercase()
        if (!expectedPrefix.isNullOrEmpty() && expectedPrefix.startsWith("DC-") && !derivedId.startsWith(expectedPrefix, ignoreCase = true)) return null
        val pinnedX = HardwareKeystore.getPeerPublicKey(ctx, derivedId)
        if (pinnedX != null && !pinnedX.contentEquals(peerXPub)) return null
        val pinnedEdB64 = ctx.getSharedPreferences("farlo_ed_pins", Context.MODE_PRIVATE).getString(derivedId, null)
        if (pinnedEdB64 != null) {
            val pinnedEd = runCatching { Base64.decode(pinnedEdB64, Base64.NO_WRAP) }.getOrNull()
            if (pinnedEd == null || !pinnedEd.contentEquals(peerEdPub)) return null
        }
        synchronized(seenBleHandshakes) {
            if (!seenBleHandshakes.add(hsHash)) return null
            if (seenBleHandshakes.size > 256) seenBleHandshakes.iterator().let { if (it.hasNext()) { it.next(); it.remove() } }
        }
        lastVerifiedBlePeerId = derivedId
        return ephPub
    }
}
