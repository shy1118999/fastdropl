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
)
