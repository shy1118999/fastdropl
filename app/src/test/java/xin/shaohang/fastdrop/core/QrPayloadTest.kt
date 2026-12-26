package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadTest {
    @Test
    fun encodeDecodeRoundTrip() {
        val token = Bytes.fromHex("00112233445566778899aabbccddeeff")
        val original = QrPayload(
            ssid = "AndroidShare_4821",
            passphrase = "p@ss-临时",
            hostIpv4 = "192.168.43.1",
            port = 41234,
            token = token,
            security = WifiSecurity.WPA2,
        )
        val encoded = original.encode()
        assertTrue(encoded.startsWith(QrPayload.PREFIX))
        val decoded = QrPayload.decode(encoded)
        assertEquals(original.ssid, decoded.ssid)
        assertEquals(original.passphrase, decoded.passphrase)
        assertEquals(original.hostIpv4, decoded.hostIpv4)
        assertEquals(original.port, decoded.port)
        assertEquals(original.security, decoded.security)
        assertArrayEquals(original.token, decoded.token)
        assertEquals(original, decoded)
    }

    @Test
    fun compactEnoughForQr() {
        val payload = QrPayload(
            ssid = "DIRECT-FD-Phone",
            passphrase = "abcdefgh",
            hostIpv4 = "192.168.49.1",
            port = 8989,
            token = QrPayload.randomToken(),
            security = WifiSecurity.WPA3,
        )
        assertTrue(payload.encode().length < 180)
    }

    @Test
    fun rejectsGarbage() {
        assertNull(QrPayload.tryDecode("https://example.com"))
        assertNull(QrPayload.tryDecode("FD1.not-valid"))
        assertNull(QrPayload.tryDecode(""))
    }

    @Test
    fun stripsQuotedSsid() {
        assertEquals("AndroidShare_1", QrPayload.stripQuotes("\"AndroidShare_1\""))
        assertEquals("plain", QrPayload.stripQuotes("plain"))
    }
}
