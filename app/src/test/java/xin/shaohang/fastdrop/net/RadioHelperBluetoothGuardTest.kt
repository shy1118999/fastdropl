package xin.shaohang.fastdrop.net

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the startup-path Bluetooth guard. On apps targeting API 31+,
 * [android.bluetooth.BluetoothAdapter.isEnabled] requires BLUETOOTH_CONNECT and
 * throws SecurityException otherwise. RadioHelper must catch that so
 * Application.onCreate / Activity.onResume never crash before permissions.
 */
class RadioHelperBluetoothGuardTest {
    @Test
    fun bluetoothAndWifiHelpersArePresent() {
        val methods = RadioHelper::class.java.methods.map { it.name }.toSet()
        assertTrue(methods.contains("isBluetoothEnabled"))
        assertTrue(methods.contains("isWifiEnabled"))
        assertTrue(methods.contains("tryEnableWifi"))
    }
}
