package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xin.shaohang.fastdrop.core.HotspotInfo
import xin.shaohang.fastdrop.core.WifiSecurity
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HotspotException(message: String) : Exception(message)

/** A local-only hotspot owned by this app. Call from the main thread. */
class Hotspot(
    private val context: Context,
    /** The system stopped a running hotspot. */
    private val onLost: () -> Unit,
) : Closeable {
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var closed = false

    suspend fun start(): HotspotInfo {
        closed = false
        val before = LocalNetworks.ipv4Addresses().toSet()
        val started = withTimeoutOrNull(20_000) { request() }
            ?: run {
                close()
                throw HotspotException("开启热点超时，请关闭系统热点后重试")
            }
        // The interface address appears shortly after the callback.
        withTimeoutOrNull(5_000) {
            while ((LocalNetworks.ipv4Addresses() - before).isEmpty()) delay(200)
        }
        if (reservation !== started) throw HotspotException("系统关闭了热点")
        return describe(started)
    }

    @SuppressLint("MissingPermission")
    private suspend fun request(): WifiManager.LocalOnlyHotspotReservation =
        suspendCancellableCoroutine { continuation ->
            val callback = object : WifiManager.LocalOnlyHotspotCallback() {
                private var mine: WifiManager.LocalOnlyHotspotReservation? = null

                override fun onStarted(result: WifiManager.LocalOnlyHotspotReservation) {
                    if (closed || !continuation.isActive) {
                        result.close()
                        return
                    }
                    mine = result
                    reservation = result
                    continuation.resume(result)
                }

                override fun onStopped() {
                    // Ignore a hotspot that has already been let go of.
                    if (mine == null || reservation !== mine) return
                    close()
                    onLost()
                }

                override fun onFailed(reason: Int) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(HotspotException(failureText(reason)))
                    }
                }
            }
            try {
                Radios.wifiManager(context).startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
            } catch (e: SecurityException) {
                continuation.resumeWithException(HotspotException("缺少开启热点所需的权限或位置开关"))
            } catch (e: IllegalStateException) {
                continuation.resumeWithException(HotspotException("系统热点正忙，请稍后重试"))
            }
        }

    override fun close() {
        closed = true
        runCatching { reservation?.close() }
        reservation = null
    }

    @Suppress("DEPRECATION")
    private fun describe(result: WifiManager.LocalOnlyHotspotReservation): HotspotInfo {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = result.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.bytes?.let { String(it) }
            } else {
                config.ssid
            }
            val security = when (config.securityType) {
                SoftApConfiguration.SECURITY_TYPE_OPEN -> WifiSecurity.OPEN
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> WifiSecurity.WPA3
                else -> WifiSecurity.WPA2
            }
            HotspotInfo(ssid.orEmpty(), config.passphrase.orEmpty(), security)
        } else {
            val config = result.wifiConfiguration ?: throw HotspotException("无法读取热点信息")
            val pass = config.preSharedKey.orEmpty().removeSurrounding("\"")
            val security = if (pass.isEmpty()) WifiSecurity.OPEN else WifiSecurity.WPA2
            HotspotInfo(config.SSID.orEmpty(), pass, security)
        }
        val ssid = info.ssid.removeSurrounding("\"")
        if (ssid.isEmpty()) throw HotspotException("无法读取热点名称")
        return info.copy(ssid = ssid)
    }

    private fun failureText(reason: Int) = when (reason) {
        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL -> "没有可用的 Wi-Fi 信道"
        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE -> "请先关闭系统热点"
        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED -> "系统禁止本机开启热点"
        else -> "系统无法开启热点"
    }
}
