package xin.shaohang.fastdrop.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object AppPermissions {
    fun bluetoothPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_SCAN
            list += Manifest.permission.BLUETOOTH_ADVERTISE
            list += Manifest.permission.BLUETOOTH_CONNECT
        }
        return list.toTypedArray()
    }

    fun sendPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.NEARBY_WIFI_DEVICES
            list += Manifest.permission.POST_NOTIFICATIONS
        } else {
            // Android 8–12：热点 / P2P / 蓝牙扫描依赖定位权限（本应用不采集位置）。
            list += Manifest.permission.ACCESS_FINE_LOCATION
            list += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        list += bluetoothPermissions()
        return list.distinct().toTypedArray()
    }

    fun receivePermissions(): Array<String> {
        val list = sendPermissions().toMutableList()
        list += Manifest.permission.CAMERA
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            list += Manifest.permission.WRITE_EXTERNAL_STORAGE
            list += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return list.distinct().toTypedArray()
    }

    fun missing(context: Context, permissions: Array<String>): List<String> {
        return permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasAll(context: Context, permissions: Array<String>): Boolean = missing(context, permissions).isEmpty()

    fun needsLocationService(context: Context): Boolean = !isLocationEnabled(context)

    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    fun appDetailsSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
    }

    fun chineseLabel(permission: String): String = when (permission) {
        Manifest.permission.CAMERA -> "相机（扫码备用）"
        Manifest.permission.NEARBY_WIFI_DEVICES -> "附近 Wi-Fi 设备"
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        -> "位置信息（仅用于发现附近设备，不采集行踪）"
        Manifest.permission.POST_NOTIFICATIONS -> "通知（前台传输提示）"
        Manifest.permission.BLUETOOTH_SCAN -> "蓝牙扫描"
        Manifest.permission.BLUETOOTH_ADVERTISE -> "蓝牙广播"
        Manifest.permission.BLUETOOTH_CONNECT -> "蓝牙连接"
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
        Manifest.permission.READ_EXTERNAL_STORAGE,
        -> "存储（保存接收文件）"
        else -> permission.substringAfterLast('.')
    }

    fun denialMessage(denied: List<String>): String {
        if (denied.isEmpty()) {
            return "未授予必要权限。可再次点「授予权限」，或到系统设置中开启。"
        }
        val names = denied.distinct().joinToString("、") { chineseLabel(it) }
        return "以下权限被拒绝：$names。\n请再次授权；若系统不再弹出，请点「打开应用设置」手动开启。"
    }
}
