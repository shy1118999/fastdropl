package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import xin.shaohang.fastdrop.core.QrPayload
import xin.shaohang.fastdrop.core.WifiSecurity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class HotspotController(
    context: Context,
) : DirectLinkController {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val handler = Handler(Looper.getMainLooper())
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private val abandoned = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    override fun start(): DirectLinkInfo {
        abandoned.set(false)
        val latch = CountDownLatch(1)
        val error = AtomicReference<String?>(null)
        val started = AtomicReference<WifiManager.LocalOnlyHotspotReservation?>(null)

        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                if (abandoned.get()) {
                    try {
                        reservation.close()
                    } catch (_: Exception) {
                    }
                    return
                }
                started.set(reservation)
                latch.countDown()
            }

            override fun onFailed(reason: Int) {
                error.set(failureMessage(reason))
                latch.countDown()
            }

            override fun onStopped() = Unit
        }

        handler.post {
            try {
                wifiManager.startLocalOnlyHotspot(callback, handler)
            } catch (e: Exception) {
                error.set(e.message ?: "无法启动临时热点")
                latch.countDown()
            }
        }

        if (!latch.await(20, TimeUnit.SECONDS)) {
            abandoned.set(true)
            started.get()?.let {
                try {
                    it.close()
                } catch (_: Exception) {
                }
            }
            throw IllegalStateException("启动临时热点超时，请关闭系统热点后重试")
        }
        if (abandoned.get()) {
            started.get()?.let {
                try {
                    it.close()
                } catch (_: Exception) {
                }
            }
            throw IllegalStateException("临时热点已取消")
        }
        error.get()?.let { throw IllegalStateException(it) }
        val res = started.get() ?: throw IllegalStateException("临时热点未就绪")
        reservation = res

        val creds = readCredentials(res)
        val ip = HostAddressFinder.waitForHotspotIpv4()
            ?: throw IllegalStateException("无法获取热点地址，请稍后重试")
        return DirectLinkInfo(
            ssid = creds.first,
            passphrase = creds.second,
            hostIpv4 = ip,
            security = creds.third,
            mode = LinkMode.LOCAL_ONLY_HOTSPOT,
        )
    }

    override fun stop() {
        abandoned.set(true)
        try {
            reservation?.close()
        } catch (_: Exception) {
        }
        reservation = null
    }

    @Suppress("DEPRECATION")
    private fun readCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation,
    ): Triple<String, String, WifiSecurity> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cfg: SoftApConfiguration = reservation.softApConfiguration
            val utf8Bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    cfg.wifiSsid?.bytes
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val ssidRaw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cfg.wifiSsid?.toString() ?: cfg.ssid
            } else {
                cfg.ssid
            }
            val ssid = QrPayload.normalizeSsid(ssidRaw, utf8Bytes)
            val pass = cfg.passphrase.orEmpty()
            val security = when (cfg.securityType) {
                SoftApConfiguration.SECURITY_TYPE_OPEN -> WifiSecurity.OPEN
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> WifiSecurity.WPA3
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION -> WifiSecurity.WPA2
                else -> WifiSecurity.WPA2
            }
            if (ssid.isBlank()) throw IllegalStateException("热点名称为空")
            return Triple(ssid, pass, security)
        }
        val cfg: WifiConfiguration = reservation.wifiConfiguration
            ?: throw IllegalStateException("无法读取热点配置")
        val ssid = QrPayload.normalizeSsid(cfg.SSID)
        val pass = QrPayload.stripQuotes(cfg.preSharedKey.orEmpty())
        if (ssid.isBlank()) throw IllegalStateException("热点名称为空")
        return Triple(ssid, pass, WifiSecurity.WPA2)
    }

    private fun failureMessage(reason: Int): String = when (reason) {
        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL -> "当前没有可用的 Wi-Fi 信道"
        WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC -> "系统无法创建临时热点"
        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE -> "当前 Wi-Fi 模式不兼容，请关闭系统热点后重试"
        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED -> "系统禁止开启热点"
        else -> "启动临时热点失败（$reason）"
    }
}
