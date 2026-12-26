package xin.shaohang.fastdrop.session

import android.graphics.Bitmap
import android.net.Uri
import xin.shaohang.fastdrop.core.LinkTransport
import xin.shaohang.fastdrop.core.TransferPhase
import xin.shaohang.fastdrop.core.TransferProgress
import xin.shaohang.fastdrop.core.TransferRole
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.net.NearbyDevice

enum class AppScreen { HOME, HISTORY, SESSION }

enum class PendingRadioAction {
    NONE,
    /** Resume send flow after user turns Wi-Fi on. */
    CONTINUE_SEND,
    /** Resume receive / nearby discovery after Wi-Fi / Bluetooth. */
    CONTINUE_RECEIVE,
}

data class SessionUiState(
    val screen: AppScreen = AppScreen.HOME,
    val phase: TransferPhase = TransferPhase.IDLE,
    val role: TransferRole? = null,
    val pickedFiles: List<PickedFile> = emptyList(),
    val qrBitmap: Bitmap? = null,
    val qrText: String? = null,
    val statusText: String = "",
    val errorText: String? = null,
    val vpnActive: Boolean = false,
    val usedP2pFallback: Boolean = false,
    val linkTransport: LinkTransport? = null,
    val canSwitchToHotspot: Boolean = false,
    val nearbyDevices: List<NearbyDevice> = emptyList(),
    val progress: TransferProgress? = null,
    val savedUris: List<Uri> = emptyList(),
    val keepScreenOn: Boolean = false,
    val displayName: String = "",
    val wifiEnabled: Boolean = true,
    val bluetoothEnabled: Boolean = true,
    /** True after setWifiEnabled + poll still left Wi-Fi off; UI should offer the system panel. */
    val needsWifiPanel: Boolean = false,
    val wifiEnableInProgress: Boolean = false,
    /** True when Bluetooth enable intent should be shown. */
    val needsBluetoothEnable: Boolean = false,
    val radioHint: String? = null,
    val pendingRadioAction: PendingRadioAction = PendingRadioAction.NONE,
    val peerDisplayName: String? = null,
    /** True after a runtime permission denial; UI should offer retry / app settings. */
    val permissionDenied: Boolean = false,
    val permissionDeniedHint: String? = null,
)
