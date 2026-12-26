package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkTransportTest {
    @Test
    fun lanDoesNotNeedWifiJoin() {
        assertFalse(LinkTransport.LAN.needsWifiJoin())
        assertTrue(LinkTransport.HOTSPOT.needsWifiJoin())
        assertTrue(LinkTransport.WIFI_DIRECT.needsWifiJoin())
    }

    @Test
    fun fromCodeRoundTrip() {
        LinkTransport.entries.forEach { t ->
            assertEquals(t, LinkTransport.fromCode(t.code))
        }
        assertEquals(LinkTransport.HOTSPOT, LinkTransport.fromCode(99))
    }
}
