package xin.shaohang.fastdrop.net

import xin.shaohang.fastdrop.core.QrPayload

enum class NearbySource {
    LAN_NSD,
    WIFI_DIRECT,
    BLUETOOTH_LE,
}

data class NearbyDevice(
    val id: String,
    val displayName: String,
    val source: NearbySource,
    val payload: QrPayload? = null,
    /** For Wi-Fi Direct peers that are not yet connected / have no payload yet. */
    val wifiDirectAddress: String? = null,
    /** BLE MAC / address used to fetch the connect payload over GATT. */
    val bleAddress: String? = null,
    /** True when GATT exposes a live send session (can auto-connect without QR). */
    val hasSession: Boolean = payload != null,
) {
    val subtitle: String = when (source) {
        NearbySource.LAN_NSD -> "同一局域网 · ${payload?.hostIpv4 ?: ""}"
        NearbySource.WIFI_DIRECT -> "Wi-Fi Direct 附近设备"
        NearbySource.BLUETOOTH_LE -> if (hasSession || payload != null) {
            "蓝牙附近 · 可直接连接"
        } else {
            "蓝牙附近 · 等待对方开始发送"
        }
    }
}
