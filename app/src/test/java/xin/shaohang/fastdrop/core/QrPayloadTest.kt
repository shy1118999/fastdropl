package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.util.Base64

class QrPayloadTest {
    @Test
    fun encodeDecodeRoundTripHotspot() {
        val token = Bytes.fromHex("00112233445566778899aabbccddeeff")
        val original = QrPayload(
            ssid = "AndroidShare_4821",
            passphrase = "p@ss-临时",
            hostIpv4 = "192.168.43.1",
            port = 41234,
            token = token,
            security = WifiSecurity.WPA2,
            transport = LinkTransport.HOTSPOT,
        )
        val encoded = original.encode()
        assertTrue(encoded.startsWith(QrPayload.PREFIX))
        val decoded = QrPayload.decode(encoded)
        assertEquals(original.ssid, decoded.ssid)
        assertEquals(original.passphrase, decoded.passphrase)
        assertEquals(original.hostIpv4, decoded.hostIpv4)
        assertEquals(original.port, decoded.port)
        assertEquals(original.security, decoded.security)
        assertEquals(LinkTransport.HOTSPOT, decoded.transport)
        assertArrayEquals(original.token, decoded.token)
        assertEquals(original, decoded)
    }

    @Test
    fun lanPayloadAllowsEmptySsid() {
        val payload = QrPayload(
            ssid = "",
            passphrase = "",
            hostIpv4 = "192.168.1.23",
            port = 7777,
            token = QrPayload.randomToken(),
            security = WifiSecurity.OPEN,
            transport = LinkTransport.LAN,
        )
        assertFalse(payload.transport.needsWifiJoin())
        val round = QrPayload.decode(payload.encode())
        assertEquals(LinkTransport.LAN, round.transport)
        assertEquals("192.168.1.23", round.hostIpv4)
        assertEquals(7777, round.port)
        assertTrue(round.encode().length < 120)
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
            transport = LinkTransport.WIFI_DIRECT,
        )
        assertTrue(payload.encode().length < 200)
        assertEquals(LinkTransport.WIFI_DIRECT, QrPayload.decode(payload.encode()).transport)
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

    @Test
    fun normalizeSsidFromWifiSsidHex() {
        val raw = "WifiSsid:" + Bytes.toHex("OfficeAP".toByteArray())
        assertEquals("OfficeAP", QrPayload.normalizeSsid(raw))
        assertEquals("MyHotspot", QrPayload.normalizeSsid("\"MyHotspot\"", "MyHotspot".toByteArray()))
    }

    @Test
    fun decodesLegacyV1AsHotspot() {
        val token = Bytes.fromHex("00112233445566778899aabbccddeeff")
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { dos ->
            dos.writeByte('F'.code)
            dos.writeByte('D'.code)
            dos.writeByte(1) // legacy version
            dos.writeByte(WifiSecurity.WPA2.code)
            val ssid = "LegacyAP".toByteArray()
            dos.writeByte(ssid.size)
            dos.write(ssid)
            val pass = "pass1234".toByteArray()
            dos.writeByte(pass.size)
            dos.write(pass)
            dos.write(InetAddress.getByName("192.168.43.1").address)
            dos.writeShort(12345)
            dos.write(token)
        }
        val encoded = QrPayload.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        val decoded = QrPayload.decode(encoded)
        assertEquals(LinkTransport.HOTSPOT, decoded.transport)
        assertEquals("LegacyAP", decoded.ssid)
        assertEquals(12345, decoded.port)
        assertArrayEquals(token, decoded.token)
    }
}
