package xin.shaohang.fastdrop.net

import xin.shaohang.fastdrop.core.LinkTransport
import xin.shaohang.fastdrop.core.WifiSecurity

data class DirectLinkInfo(
    val ssid: String,
    val passphrase: String,
    val hostIpv4: String,
    val security: WifiSecurity,
    val mode: LinkMode,
) {
    fun toTransport(): LinkTransport = when (mode) {
        LinkMode.LAN -> LinkTransport.LAN
        LinkMode.LOCAL_ONLY_HOTSPOT -> LinkTransport.HOTSPOT
        LinkMode.WIFI_DIRECT -> LinkTransport.WIFI_DIRECT
    }
}

enum class LinkMode { LAN, LOCAL_ONLY_HOTSPOT, WIFI_DIRECT }

interface DirectLinkController {
    fun start(): DirectLinkInfo
    fun stop()
}

/** No-op controller for same-LAN mode (no hotspot to tear down). */
class LanLinkController(
    private val hostIpv4: String,
) : DirectLinkController {
    override fun start(): DirectLinkInfo = DirectLinkInfo(
        ssid = "",
        passphrase = "",
        hostIpv4 = hostIpv4,
        security = WifiSecurity.OPEN,
        mode = LinkMode.LAN,
    )

    override fun stop() = Unit
}
