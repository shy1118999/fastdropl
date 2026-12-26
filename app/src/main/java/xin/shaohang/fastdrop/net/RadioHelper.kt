package xin.shaohang.fastdrop.net

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings

/**
 * Wi-Fi / Bluetooth enable helpers respecting Android 10+ restrictions.
 *
 * Apps targeting API 29+ cannot silently toggle Wi-Fi via [WifiManager.setWifiEnabled].
 * Bluetooth enable should go through [BluetoothAdapter.ACTION_REQUEST_ENABLE].
 */
object RadioHelper {
    enum class WifiEnableResult {
        ALREADY_ON,
        ENABLED,
        NEEDS_USER_PANEL,
        UNAVAILABLE,
    }

    fun isWifiEnabled(context: Context): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return false
        return wifi.isWifiEnabled
    }

    /**
     * Best-effort enable: silent on Android 8–9 when still allowed; otherwise ask the user
     * via [wifiSettingsIntent].
     */
    @Suppress("DEPRECATION")
    fun tryEnableWifi(context: Context): WifiEnableResult {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return WifiEnableResult.UNAVAILABLE
        if (wifi.isWifiEnabled) return WifiEnableResult.ALREADY_ON
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val ok = try {
                wifi.isWifiEnabled = true
                true
            } catch (_: Exception) {
                false
            }
            if (ok && wifi.isWifiEnabled) WifiEnableResult.ENABLED else WifiEnableResult.NEEDS_USER_PANEL
        } else {
            WifiEnableResult.NEEDS_USER_PANEL
        }
    }

    fun wifiSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }
    }

    fun isBluetoothEnabled(context: Context): Boolean {
        val adapter = bluetoothAdapter(context) ?: return false
        return adapter.isEnabled
    }

    fun bluetoothEnableIntent(): Intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)

    fun bluetoothAdapter(context: Context): BluetoothAdapter? {
        val mgr = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    fun hasBluetoothLe(context: Context): Boolean {
        return context.packageManager.hasSystemFeature("android.hardware.bluetooth_le") &&
            bluetoothAdapter(context) != null
    }
}
