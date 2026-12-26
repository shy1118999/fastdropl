package xin.shaohang.fastdrop.core

/**
 * How the receiver should reach the sender.
 * - [LAN]: both phones already share a Wi-Fi / LAN; TCP only, no hotspot join.
 * - [HOTSPOT]: sender runs LocalOnlyHotspot; receiver joins then TCP.
 * - [WIFI_DIRECT]: sender runs Wi-Fi Direct group; receiver joins then TCP.
 */
enum class LinkTransport(val code: Int) {
    LAN(0),
    HOTSPOT(1),
    WIFI_DIRECT(2),
    ;

    fun needsWifiJoin(): Boolean = this != LAN

    fun labelZh(): String = when (this) {
        LAN -> "同一局域网"
        HOTSPOT -> "临时 Wi-Fi 热点"
        WIFI_DIRECT -> "Wi-Fi Direct"
    }

    companion object {
        fun fromCode(code: Int): LinkTransport =
            entries.firstOrNull { it.code == code } ?: HOTSPOT
    }
}
