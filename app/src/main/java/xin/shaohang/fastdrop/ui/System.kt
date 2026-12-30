package xin.shaohang.fastdrop.ui

import android.Manifest
import android.app.DownloadManager
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import xin.shaohang.fastdrop.data.RECEIVE_FOLDER

/*
 * Permissions are asked for once on entry and never block: a refusal only
 * disables the matching path.
 */
object Permissions {
    private fun bluetooth() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    } else {
        emptyList()
    }

    private val location =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun notifications() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        listOf(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        emptyList()
    }

    fun send(): List<String> {
        val hotspot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            location
        }
        return hotspot + bluetooth() + notifications()
    }

    fun receive(): List<String> {
        val list = mutableListOf(Manifest.permission.CAMERA)
        list += bluetooth()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) list += location
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) list += Manifest.permission.WRITE_EXTERNAL_STORAGE
        list += notifications()
        return list
    }

    fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

/** Returns a function that requests what is missing and then runs the action either way. */
@Composable
fun rememberPermissionGate(): (List<String>, () -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pending?.invoke()
        pending = null
    }
    return { wanted, then ->
        val missing = wanted.filterNot { Permissions.granted(context, it) }
        if (missing.isEmpty()) {
            then()
        } else {
            pending = then
            launcher.launch(missing.toTypedArray())
        }
    }
}

/** Re-reads a system setting every second, for switches that have no convenient callback. */
@Composable
fun <T> polled(read: () -> T): T {
    val value by produceState(read()) {
        while (true) {
            delay(1_000)
            value = read()
        }
    }
    return value
}

fun Context.tryStart(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

fun Context.openWifiSettings() {
    val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Settings.Panel.ACTION_WIFI
    } else {
        Settings.ACTION_WIFI_SETTINGS
    }
    tryStart(Intent(action))
}

fun Context.openLocationSettings() {
    tryStart(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
}

fun Context.openAppSettings() {
    tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}

/** Asks the system to turn Bluetooth on; without permission to ask, opens app settings. */
@Composable
fun rememberEnableBluetooth(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    return {
        runCatching { launcher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            .onFailure { context.openAppSettings() }
    }
}

fun Context.clipboardText(): String? =
    getSystemService(ClipboardManager::class.java).primaryClip
        ?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)
        ?.coerceToText(this)
        ?.toString()
        ?.ifEmpty { null }

fun Context.copyText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("递一下", text))
    // Android 13 and later confirm a copy themselves.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast("已复制")
}

fun Context.openFile(uri: String, mime: String?) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mime ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (!tryStart(intent)) toast("无法打开，文件可能已移动，或没有能打开它的应用")
}

fun Context.openReceiveFolder() {
    val folder = DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents",
        "primary:Download/$RECEIVE_FOLDER",
    )
    val opened = tryStart(
        Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR),
    ) || tryStart(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
    if (!opened) toast("请用系统文件应用打开 下载/$RECEIVE_FOLDER")
}
