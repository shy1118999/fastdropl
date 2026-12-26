package xin.shaohang.fastdrop.net

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build

/** Read-only radio state. Every probe tolerates missing permissions. */
object Radios {
    fun wifiManager(context: Context) =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    fun isWifiOn(context: Context): Boolean =
        runCatching { wifiManager(context).isWifiEnabled }.getOrDefault(false)

    fun bluetoothAdapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun hasBluetoothLe(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            bluetoothAdapter(context) != null

    fun isBluetoothOn(context: Context): Boolean =
        runCatching { bluetoothAdapter(context)?.isEnabled == true }.getOrDefault(false)

    fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun canScanBluetooth(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> granted(context, Manifest.permission.BLUETOOTH_SCAN)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> granted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        else -> granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /** Before Android 13 both the hotspot and BLE scanning need the location switch. */
    fun locationSwitchMissing(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return false
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            !manager.isLocationEnabled
        } else {
            !manager.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
                !manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    /** True when the chip can run a hotspot without dropping the current Wi-Fi. */
    fun supportsHotspotAlongsideWifi(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            wifiManager(context).isStaApConcurrencySupported
}
