package xin.shaohang.fastdrop.net

import xin.shaohang.fastdrop.core.WifiSecurity

data class DirectLinkInfo(
    val ssid: String,
    val passphrase: String,
    val hostIpv4: String,
    val security: WifiSecurity,
    val mode: LinkMode,
)

enum class LinkMode { LOCAL_ONLY_HOTSPOT, WIFI_DIRECT }

interface DirectLinkController {
    fun start(): DirectLinkInfo
    fun stop()
}
