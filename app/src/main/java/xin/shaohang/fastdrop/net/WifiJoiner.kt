package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import xin.shaohang.fastdrop.core.QrPayload
import xin.shaohang.fastdrop.core.WifiSecurity
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class WifiJoiner(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    @Volatile
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    var boundNetwork: Network? = null
        private set

    private var legacyNetId: Int = -1

    fun join(payload: QrPayload, timeoutMs: Long = 45_000L): Network {
        if (payload.ssid.isBlank()) {
            throw IllegalStateException("二维码缺少 Wi-Fi 名称，无法加入临时网络")
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                joinWithSpecifier(payload, timeoutMs)
            } else {
                joinLegacy(payload, timeoutMs)
            }
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    fun release() {
        try {
            connectivity.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
        callback?.let {
            try {
                connectivity.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        callback = null
        boundNetwork = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && legacyNetId != -1) {
            try {
                @Suppress("DEPRECATION")
                wifiManager.removeNetwork(legacyNetId)
                @Suppress("DEPRECATION")
                wifiManager.reconnect()
            } catch (_: Exception) {
            }
            legacyNetId = -1
        }
    }

    @SuppressLint("MissingPermission")
    private fun joinWithSpecifier(payload: QrPayload, timeoutMs: Long): Network {
        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(payload.ssid)
        when (payload.security) {
            WifiSecurity.OPEN -> Unit
            WifiSecurity.WPA3 -> {
                if (payload.passphrase.isNotEmpty()) {
                    specifierBuilder.setWpa3Passphrase(payload.passphrase)
                }
            }
            WifiSecurity.WPA2 -> {
                if (payload.passphrase.isNotEmpty()) {
                    specifierBuilder.setWpa2Passphrase(payload.passphrase)
                }
            }
        }
        // Some OEM hotspots report WPA3 but clients only succeed with WPA2 PSK.
        if (payload.security == WifiSecurity.WPA3 && payload.passphrase.isNotEmpty()) {
            // Prefer WPA3 first; fallback retried by caller if needed.
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val latch = CountDownLatch(1)
        val result = AtomicReference<Network?>(null)
        val error = AtomicReference<String?>(null)
        val completed = AtomicBoolean(false)

        fun completeOnce(block: () -> Unit) {
            if (completed.compareAndSet(false, true)) {
                block()
                latch.countDown()
            }
        }

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                boundNetwork = network
                tryBind(network)
                if (hasIpv4(network)) {
                    completeOnce { result.set(network) }
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                boundNetwork = network
                tryBind(network)
                if (hasIpv4(linkProperties)) {
                    completeOnce { result.set(network) }
                }
            }

            override fun onUnavailable() {
                completeOnce {
                    error.set("未加入对方临时 Wi-Fi。请在系统弹窗中点「连接」，或确认双方距离较近后重试")
                }
            }

            override fun onLost(network: Network) {
                if (result.get() == null) {
                    completeOnce {
                        error.set("临时 Wi-Fi 已断开，请重新扫码")
                    }
                }
            }
        }
        callback = cb
        connectivity.requestNetwork(request, cb, timeoutMs.toInt().coerceAtLeast(1_000))
        if (!latch.await(timeoutMs + 2_000L, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException(
                "加入对方临时 Wi-Fi 超时。请在系统弹窗中允许连接，关闭 VPN 后重试；若仍失败，可让双方先连同一路由器 Wi-Fi",
            )
        }
        error.get()?.let { throw IllegalStateException(it) }
        val network = result.get() ?: throw IllegalStateException("未获得直连网络")
        tryBind(network)
        return network
    }

    /**
     * Retry join with WPA2 PSK when WPA3 join fails on OEM SoftAP.
     */
    fun joinBestEffort(payload: QrPayload, timeoutMs: Long = 45_000L): Network {
        return try {
            join(payload, timeoutMs)
        } catch (first: Exception) {
            if (payload.security == WifiSecurity.WPA3 && payload.passphrase.isNotEmpty()) {
                release()
                join(payload.copy(security = WifiSecurity.WPA2), timeoutMs)
            } else {
                throw first
            }
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun joinLegacy(payload: QrPayload, timeoutMs: Long): Network {
        if (!wifiManager.isWifiEnabled) {
            wifiManager.isWifiEnabled = true
            Thread.sleep(800)
        }
        val config = WifiConfiguration().apply {
            SSID = "\"${payload.ssid}\""
            if (payload.passphrase.isNotEmpty()) {
                preSharedKey = "\"${payload.passphrase}\""
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            } else {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            }
            status = WifiConfiguration.Status.ENABLED
        }
        val netId = wifiManager.addNetwork(config)
        if (netId == -1) throw IllegalStateException("无法添加临时网络配置")
        legacyNetId = netId
        wifiManager.disconnect()
        wifiManager.enableNetwork(netId, true)
        wifiManager.reconnect()

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val currentSsid = QrPayload.stripQuotes(wifiManager.connectionInfo?.ssid.orEmpty())
            if (currentSsid == payload.ssid) {
                val network = findWifiNetwork()
                if (network != null) {
                    boundNetwork = network
                    tryBind(network)
                    return network
                }
            }
            Thread.sleep(400)
        }
        throw IllegalStateException("加入对方临时 Wi-Fi 超时，请靠近发送方后重试")
    }

    private fun tryBind(network: Network) {
        try {
            connectivity.bindProcessToNetwork(network)
        } catch (_: Exception) {
        }
    }

    private fun hasIpv4(network: Network): Boolean {
        val lp = connectivity.getLinkProperties(network) ?: return false
        return hasIpv4(lp)
    }

    private fun hasIpv4(lp: LinkProperties): Boolean {
        return lp.linkAddresses.any { it.address is Inet4Address }
    }

    private fun findWifiNetwork(): Network? {
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                val lp = connectivity.getLinkProperties(network)
                if (lp != null && hasIpv4(lp)) return network
            }
        }
        return connectivity.activeNetwork
    }
}
