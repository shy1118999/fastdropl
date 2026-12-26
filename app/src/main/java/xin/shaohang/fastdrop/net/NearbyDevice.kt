package xin.shaohang.fastdrop.net

import xin.shaohang.fastdrop.core.QrPayload

enum class NearbySource {
    LAN_NSD,
    WIFI_DIRECT,
}

data class NearbyDevice(
    val id: String,
    val displayName: String,
    val source: NearbySource,
    val payload: QrPayload? = null,
    /** For Wi-Fi Direct peers that are not yet connected / have no payload yet. */
    val wifiDirectAddress: String? = null,
) {
    val subtitle: String = when (source) {
        NearbySource.LAN_NSD -> "同一局域网 · ${payload?.hostIpv4 ?: ""}"
        NearbySource.WIFI_DIRECT -> "Wi-Fi Direct 附近设备"
    }
}
