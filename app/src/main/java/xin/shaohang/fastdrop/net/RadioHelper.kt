package xin.shaohang.fastdrop.net

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings

/**
 * Wi-Fi / Bluetooth enable helpers.
 *
 * [WifiManager.setWifiEnabled] is always invoked when Wi-Fi is off.
 * Apps targeting API 29+ get `false` and no radio change; the caller must poll
 * and, if still off, open the system panel. Apps targeting API 28 or lower may
 * still toggle Wi-Fi, and on recent Android versions a confirmation dialog can
 * appear — polling covers that wait.
 *
 * [BluetoothAdapter.isEnabled] requires [android.Manifest.permission.BLUETOOTH_CONNECT]
 * when targeting Android 12+. Calling it before the user grants that runtime
 * permission throws [SecurityException] and must never run unguarded on the
 * Application / Activity startup path.
 */
object RadioHelper {
    enum class WifiEnableResult {
        ALREADY_ON,
        /** setWifiEnabled returned true: already on or enable started / dialog shown. */
        REQUEST_ACCEPTED,
        /** setWifiEnabled returned false. Typical for targetSdk 29+. */
        REQUEST_REJECTED,
        UNAVAILABLE,
    }

    fun isWifiEnabled(context: Context): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return false
        return try {
            wifi.isWifiEnabled
        } catch (_: Exception) {
            false
        }
    }

    fun isWifiEnabling(context: Context): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return false
        return try {
            wifi.wifiState == WifiManager.WIFI_STATE_ENABLING
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Always call the public API. Do not skip to the settings panel first.
     */
    @Suppress("DEPRECATION")
    fun tryEnableWifi(context: Context): WifiEnableResult {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return WifiEnableResult.UNAVAILABLE
        if (isWifiEnabled(context)) return WifiEnableResult.ALREADY_ON
        val accepted = try {
            wifi.setWifiEnabled(true)
        } catch (_: Exception) {
            false
        }
        return if (accepted || isWifiEnabled(context)) {
            WifiEnableResult.REQUEST_ACCEPTED
        } else {
            WifiEnableResult.REQUEST_REJECTED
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
        return try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            // Targeting API 31+: isEnabled requires BLUETOOTH_CONNECT.
            false
        } catch (_: Exception) {
            false
        }
    }

    fun bluetoothEnableIntent(): Intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)

    fun bluetoothAdapter(context: Context): BluetoothAdapter? {
        return try {
            val mgr = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            mgr?.adapter
        } catch (_: Exception) {
            null
        }
    }

    fun hasBluetoothLe(context: Context): Boolean {
        return try {
            context.packageManager.hasSystemFeature("android.hardware.bluetooth_le") &&
                bluetoothAdapter(context) != null
        } catch (_: Exception) {
            false
        }
    }
}
