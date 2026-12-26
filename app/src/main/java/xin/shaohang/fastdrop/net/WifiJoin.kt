package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xin.shaohang.fastdrop.core.HotspotInfo
import xin.shaohang.fastdrop.core.WifiSecurity
import java.io.Closeable
import java.net.Inet4Address
import javax.net.SocketFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class JoinException(message: String) : Exception(message)

/** Temporary connection to the sender's hotspot; [close] restores the previous Wi-Fi. */
class WifiJoin(private val context: Context) : Closeable {
    class Joined(val factory: SocketFactory, val gateways: List<String>)

    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var legacyNetworkId = -1

    suspend fun join(hotspot: HotspotInfo): Joined {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return joinLegacy(hotspot)
        return try {
            joinWithSpecifier(hotspot)
        } catch (e: JoinException) {
            // Some vendor hotspots advertise WPA3 but only accept WPA2 clients.
            if (hotspot.security != WifiSecurity.WPA3) throw e
            close()
            joinWithSpecifier(hotspot.copy(security = WifiSecurity.WPA2))
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun joinWithSpecifier(hotspot: HotspotInfo): Joined {
        val specifier = WifiNetworkSpecifier.Builder().setSsid(hotspot.ssid).apply {
            when (hotspot.security) {
                WifiSecurity.OPEN -> Unit
                WifiSecurity.WPA2 -> setWpa2Passphrase(hotspot.passphrase)
                WifiSecurity.WPA3 -> setWpa3Passphrase(hotspot.passphrase)
            }
        }.build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val listener = object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    if (!continuation.isActive) return
                    if (properties.linkAddresses.none { it.address is Inet4Address }) return
                    continuation.resume(Joined(network.socketFactory, gatewaysOf(properties)))
                }

                override fun onUnavailable() {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            JoinException("没有连上对方热点。请在系统弹窗中点「连接」，并靠近对方"),
                        )
                    }
                }
            }
            callback = listener
            continuation.invokeOnCancellation { close() }
            connectivity.requestNetwork(request, listener, 45_000)
        }
    }

    private fun gatewaysOf(properties: LinkProperties): List<String> {
        val dhcp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) properties.dhcpServerAddress else null
        return (listOfNotNull(dhcp) + properties.routes.mapNotNull { it.gateway })
            .filter { it is Inet4Address && !it.isAnyLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private suspend fun joinLegacy(hotspot: HotspotInfo): Joined {
        val wifi = Radios.wifiManager(context)
        val config = WifiConfiguration().apply {
            SSID = "\"${hotspot.ssid}\""
            if (hotspot.security == WifiSecurity.OPEN) {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            } else {
                preSharedKey = "\"${hotspot.passphrase}\""
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            }
        }
        legacyNetworkId = wifi.addNetwork(config)
        if (legacyNetworkId == -1) throw JoinException("系统不允许添加临时网络")
        wifi.disconnect()
        wifi.enableNetwork(legacyNetworkId, true)
        wifi.reconnect()

        return withTimeoutOrNull(30_000) {
            var joined: Joined? = null
            while (joined == null) {
                delay(500)
                if (wifi.connectionInfo?.ssid?.removeSurrounding("\"") != hotspot.ssid) continue
                val network = LocalNetworks.wifiNetworks(context).firstOrNull() ?: continue
                val gateway = wifi.dhcpInfo?.gateway ?: 0
                if (gateway == 0) continue
                // DhcpInfo packs the address little-endian.
                val address = (0..3).joinToString(".") { ((gateway ushr (it * 8)) and 0xFF).toString() }
                joined = Joined(network.socketFactory, listOf(address))
            }
            joined
        } ?: throw JoinException("连接对方热点超时，请靠近对方后重试")
    }

    @Suppress("DEPRECATION")
    override fun close() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        if (legacyNetworkId != -1) {
            runCatching {
                val wifi = Radios.wifiManager(context)
                wifi.removeNetwork(legacyNetworkId)
                wifi.reconnect()
            }
            legacyNetworkId = -1
        }
    }
}
