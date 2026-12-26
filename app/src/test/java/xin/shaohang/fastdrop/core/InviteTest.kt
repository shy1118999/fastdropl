package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteTest {
    private val full = Invite(
        sessionId = -12345,
        token = Invite.newToken(),
        port = 40123,
        hosts = listOf("192.168.1.20", "10.0.0.255"),
        hotspot = HotspotInfo("AndroidShare_1234", "密码 pass\"word", WifiSecurity.WPA3),
    )

    @Test
    fun roundTripsEveryField() {
        val decoded = Invite.decode(full.encode())!!
        assertEquals(full.sessionId, decoded.sessionId)
        assertArrayEquals(full.token, decoded.token)
        assertEquals(full.port, decoded.port)
        assertEquals(full.hosts, decoded.hosts)
        assertEquals(full.hotspot, decoded.hotspot)
    }

    @Test
    fun worksWithoutHotspotOrHosts() {
        val decoded = Invite.decode(full.copy(hosts = emptyList(), hotspot = null).encode())!!
        assertTrue(decoded.hosts.isEmpty())
        assertNull(decoded.hotspot)
    }

    @Test
    fun rejectsForeignAndDamagedCodes() {
        val good = full.encode()
        assertNotNull(Invite.decode("  $good\n"))
        assertNull(Invite.decode("https://example.com"))
        assertNull(Invite.decode("FD3.!!!"))
        assertNull(Invite.decode(good.dropLast(8)))
        assertNull(Invite.decode(good + "AAAA"))
    }

    @Test
    fun worstCaseFitsNsdTxtRecordAndBleAttribute() {
        val hosts = List(Invite.MAX_HOSTS) { "192.168.100.$it" }
        // NSD never carries the hotspot; each TXT entry is limited to 255 bytes.
        assertTrue("i=".length + full.copy(hosts = hosts, hotspot = null).encode().length <= 255)
        val longest = full.copy(hosts = hosts, hotspot = HotspotInfo("s".repeat(32), "p".repeat(63), WifiSecurity.WPA2))
        // A GATT attribute value is limited to 512 bytes.
        assertTrue(longest.encode().length <= 512)
    }
}
