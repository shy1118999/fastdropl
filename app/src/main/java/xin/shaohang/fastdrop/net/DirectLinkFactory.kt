package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.wifi.WifiManager

class DirectLinkFactory(
    private val context: Context,
) {
    data class Started(
        val controller: DirectLinkController,
        val info: DirectLinkInfo,
        val usedFallback: Boolean,
    )

    fun startBestEffort(): Started {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (!wifi.isWifiEnabled) {
            throw IllegalStateException("请先打开 Wi-Fi")
        }
        val hotspot = HotspotController(context)
        try {
            val info = hotspot.start()
            return Started(hotspot, info, usedFallback = false)
        } catch (hotspotError: Exception) {
            hotspot.stop()
            val p2p = try {
                WifiDirectController(context)
            } catch (p2pInit: Exception) {
                throw IllegalStateException(
                    hotspotError.message ?: "无法创建临时热点",
                    hotspotError,
                )
            }
            try {
                val info = p2p.start()
                return Started(p2p, info, usedFallback = true)
            } catch (p2pError: Exception) {
                p2p.stop()
                throw IllegalStateException(
                    "无法创建临时直连：${hotspotError.message ?: "热点失败"}；${p2pError.message ?: "Wi-Fi Direct 失败"}",
                    p2pError,
                )
            }
        }
    }
}
