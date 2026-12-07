package com.desertcomm

import com.desertcomm.core.EncryptedMediaTransfer
import com.desertcomm.core.MediaActionsHelper
import com.desertcomm.p2p.NostrCrypto
import com.desertcomm.p2p.OnlineBlindRelay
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
}
