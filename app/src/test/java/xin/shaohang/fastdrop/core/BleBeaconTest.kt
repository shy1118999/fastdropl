package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BleBeaconTest {
    /** 1.x overflowed this limit, so BLE advertising never started. */
    @Test
    fun scanResponseStaysWithinLegacyLimit() {
        listOf("a", "欢快狐狸", "很长".repeat(30), "😀".repeat(20), "x".repeat(200)).forEach { name ->
            val size = BleBeacon.MANUFACTURER_OVERHEAD + BleBeacon.encode(Int.MIN_VALUE, name).size
            assertTrue("$name needs $size bytes", size <= BleBeacon.LEGACY_LIMIT)
        }
    }

    @Test
    fun roundTripsIdAndName() {
        for (id in listOf(0, 1, -1, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals(BleBeacon.Beacon(id, "欢快狐狸"), BleBeacon.decode(BleBeacon.encode(id, "欢快狐狸")))
        }
    }

    @Test
    fun clippingKeepsWholeCharacters() {
        assertEquals("你好", BleBeacon.clipUtf8("你好吗", 8))
        assertEquals("a😀", BleBeacon.clipUtf8("a😀😀", 6))
    }
}
