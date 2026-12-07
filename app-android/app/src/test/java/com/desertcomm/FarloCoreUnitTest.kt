package com.desertcomm

import com.desertcomm.core.EncryptedMediaTransfer
import com.desertcomm.core.BlossomMediaClient
import com.desertcomm.core.EnvelopeCodec
import com.desertcomm.core.MediaActionsHelper
import com.desertcomm.p2p.NostrCrypto
import com.desertcomm.p2p.OnlineBlindRelay
import com.desertcomm.p2p.WispLanMesh
import com.desertcomm.security.EncryptedMetadataStore
import com.desertcomm.security.HardwareKeystore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.UnknownHostException

class FarloCoreUnitTest {

    @Test
    fun safeDns_blocksLoopbackPrivateCgnatAndLinkLocal() {
        val blocked = listOf("127.0.0.1", "10.0.0.1", "100.64.0.1", "172.16.0.5", "192.168.1.5", "169.254.169.254", "::1")
        for (ip in blocked) {
            try {
                EncryptedMediaTransfer.safeDns.lookup(ip)
                fail("Expected SSRF block for $ip")
            } catch (_: UnknownHostException) {
                // expected
            }
        }
    }

    @Test
    fun safeDns_allowsPublicIpLiteral() {
        val res = EncryptedMediaTransfer.safeDns.lookup("1.1.1.1")
        assertEquals(1, res.size)
        assertEquals("1.1.1.1", res[0].hostAddress)
    }

    @Test
    fun mediaActionsHelper_guessMimeType_mapsKnownExtensions() {
        assertEquals("application/pdf", MediaActionsHelper.guessMimeType("doc.pdf"))
        assertEquals("application/pdf", MediaActionsHelper.guessMimeType("REPORT.PDF"))
        assertEquals("image/webp", MediaActionsHelper.guessMimeType("img.webp"))
        assertEquals("image/jpeg", MediaActionsHelper.guessMimeType("photo.jpg"))
        assertEquals("application/vnd.android.package-archive", MediaActionsHelper.guessMimeType("file.apk"))
        assertEquals("audio/*", MediaActionsHelper.guessMimeType("voice.m4a"))
        assertEquals("video/mp4", MediaActionsHelper.guessMimeType("clip.mp4"))
        assertEquals("application/zip", MediaActionsHelper.guessMimeType("archive.zip"))
        assertEquals("text/plain", MediaActionsHelper.guessMimeType("notes.txt"))
    }

    @Test
    fun nostrSha256Hex_matchesKnownVectors() {
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", NostrCrypto.sha256Hex("hello"))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", NostrCrypto.sha256Hex(""))
        assertEquals(64, NostrCrypto.sha256Hex("farlo-v6").length)
    }

    @Test
    fun onlineBlindRelay_topicForTag_normalizesUppercase() {
        assertEquals("sada_v4_ABCD1234", OnlineBlindRelay.topicForTag("abcd1234"))
        assertEquals("sada_v4_DEADBEEF", OnlineBlindRelay.topicForTag("DEADBEEF"))
    }

    @Test
    fun hardwareKeystore_deriveIdFromPubKey_isDeterministicAndDistinct() {
        val k1 = ByteArray(32) { it.toByte() }
        val k2 = ByteArray(32) { (it + 1).toByte() }
        val id1 = HardwareKeystore.deriveIdFromPubKey(k1)
        assertTrue(id1.startsWith("DC-"))
        assertEquals(11, id1.length)
        assertEquals(id1, HardwareKeystore.deriveIdFromPubKey(k1))
        assertNotEquals(id1, HardwareKeystore.deriveIdFromPubKey(k2))
    }

    @Test
    fun envelopeCodec_padAndUnpad_roundTripsExactly() {
        val msg = "Hello Farlo PQ v6.1!"
        val padded = EnvelopeCodec.padEnvelopePayload(msg)
        assertTrue(padded.startsWith("PAD|"))
        assertTrue(padded.length >= 256)
        assertEquals(msg, EnvelopeCodec.unpadEnvelopePayload(padded))
    }

    @Test
    fun envelopeCodec_unpad_handlesUnpaddedAndMalformed() {
        assertEquals("plain text", EnvelopeCodec.unpadEnvelopePayload("plain text"))
        assertEquals("PAD|999|short", EnvelopeCodec.unpadEnvelopePayload("PAD|999|short"))
    }

    @Test
    fun envelopeCodec_unwrapMediaPayload_stripsReplyAndExpiry() {
        val raw = "Alice:\nEXP|60|HDIMG|pic.jpg|1234|url|key"
        assertEquals("HDIMG|pic.jpg|1234|url|key", EnvelopeCodec.unwrapMediaPayload(raw))
    }

    @Test
    fun envelopeCodec_computeExpiryMs_validatesBounds() {
        val now = 1_000_000L
        assertEquals(now + 60_000L, EnvelopeCodec.computeExpiryMs("EXP|60|hello", now))
        assertEquals(0L, EnvelopeCodec.computeExpiryMs("EXP|2|too_short", now))
        assertEquals(0L, EnvelopeCodec.computeExpiryMs("EXP|999999|too_long", now))
        assertEquals(0L, EnvelopeCodec.computeExpiryMs("normal message", now))
    }

    @Test
    fun envelopeCodec_blindDestTag_isDeterministicAndNormalized() {
        val t1 = EnvelopeCodec.blindDestTag("dc-abcdef123456")
        val t2 = EnvelopeCodec.blindDestTag("  DC-ABCDEF123456  ")
        assertEquals(16, t1.length)
        assertEquals(t1, t2)
    }

    @Test
    fun wispLanMesh_smallEnvelope_staysSingleDatagram() {
        val env = "DTN|12345678|ABCD1234ABCD1234|0|hello"
        val frames = WispLanMesh.fragmentEnvelope(env)
        assertEquals(1, frames.size)
        assertEquals(env, WispLanMesh.ingestPacket(frames[0]))
    }

    @Test
    fun wispLanMesh_largePqEnvelope_fragmentsAndReassemblesOutOfOrder() {
        val big = "DTN|12345678|ABCD1234ABCD1234|0|" + "A".repeat(3600)
        val frames = WispLanMesh.fragmentEnvelope(big)
        assertTrue(frames.size >= 4)
        assertTrue(frames.all { it.toByteArray(Charsets.UTF_8).size <= 1400 })
        var assembled: String? = null
        for (f in frames.reversed()) {
            assembled = WispLanMesh.ingestPacket(f, 50_000L)
        }
        assertEquals(big, assembled)
    }

    @Test
    fun wispLanMesh_rejectsOversizedOrMalformedChunks() {
        assertEquals(0, WispLanMesh.fragmentEnvelope("DTN|" + "X".repeat(35_000)).size)
        assertEquals(null, WispLanMesh.ingestPacket("WCHK|bad|0|2|abc"))
        assertEquals(null, WispLanMesh.ingestPacket("WCHK|12345678|99|2|abc"))
    }

    @Test
    fun encryptedMetadataStore_setAndMapSerialization_handlesSpecialChars() {
        val setIn = setOf("DC-AAA111", "DC-BBB222")
        assertEquals(setIn, EncryptedMetadataStore.deserializeSet(EncryptedMetadataStore.serializeSet(setIn)))
        val mapIn = mapOf("DC-AAA111" to "أحمد = صديق", "GRP-123" to "مجموعة العمل")
        assertEquals(mapIn, EncryptedMetadataStore.deserializeMap(EncryptedMetadataStore.serializeMap(mapIn)))
    }

    @Test
    fun blossomMediaClient_verifiesSha256IntegrityAndRejectsTampering() {
        val blob = "encrypted-media-payload-v61".toByteArray(Charsets.UTF_8)
        val digest = BlossomMediaClient.sha256Hex(blob)
        assertEquals(64, digest.length)
        assertTrue(BlossomMediaClient.verifyBlobIntegrity(blob, digest))
        assertTrue(!BlossomMediaClient.verifyBlobIntegrity(blob + byteArrayOf(1), digest))
        assertTrue(!BlossomMediaClient.verifyBlobIntegrity(blob, "invalid-hash"))
    }
}
