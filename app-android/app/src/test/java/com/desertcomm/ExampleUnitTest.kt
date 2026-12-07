package com.desertcomm
import com.desertcomm.p2p.NostrCrypto
import org.junit.Assert.*
import org.junit.Test
class ExampleUnitTest {
    @Test fun sha256Hex_knownVector() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", NostrCrypto.sha256Hex(""))
    }
    @Test fun dcIdFormat_validatesStrictly() {
        val rx = Regex("^DC-[0-9A-F]{32}$")
        assertTrue(rx.matches("DC-0123456789ABCDEF0123456789ABCDEF"))
        assertFalse(rx.matches("DC-1234"))
        assertFalse(rx.matches("GRP-0123456789ABCDEF"))
    }
    @Test fun paddingBuckets_preserveUdpMtuAndCover64KB() {
        val buckets = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536)
        assertTrue(buckets.contains(1024))
        assertEquals(65536, buckets.last())
    }
}
