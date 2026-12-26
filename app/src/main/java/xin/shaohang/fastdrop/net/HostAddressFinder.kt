package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

object HostAddressFinder {
    data class LanEndpoint(
        val ipv4: String,
        val network: Network?,
    )

    fun findHotspotIpv4(
        preferredPrefixes: List<String> = listOf("192.168.43.", "192.168.49.", "192.168.137.", "192.168."),
    ): String? {
        val candidates = mutableListOf<Pair<String, String>>()
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        for (nif in interfaces) {
            if (!nif.isUp || nif.isLoopback) continue
            val name = nif.name.lowercase()
            val addresses = nif.inetAddresses
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    candidates += name to ip
                }
            }
        }
        if (candidates.isEmpty()) return null

        fun score(name: String, ip: String): Int {
            var s = 0
            if (name.contains("ap") || name.startsWith("swlan") || name.contains("softap")) s += 50
            if (name.startsWith("wlan") || name.startsWith("p2p") || name.contains("wigig")) s += 20
            preferredPrefixes.forEachIndexed { index, prefix ->
                if (ip.startsWith(prefix)) s += (preferredPrefixes.size - index) * 5
            }
            if (ip.endsWith(".1")) s += 8
            return s
        }

        return candidates.maxByOrNull { score(it.first, it.second) }?.second
    }

    fun waitForHotspotIpv4(timeoutMs: Long = 8_000L, intervalMs: Long = 250L): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: String? = null
        while (System.currentTimeMillis() < deadline) {
            last = findHotspotIpv4()
            if (last != null) return last
            Thread.sleep(intervalMs)
        }
        return last
    }

    /** Current Wi-Fi (non-VPN) IPv4 suitable for same-LAN TCP. */
    fun findLanEndpoint(context: Context): LanEndpoint? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val networks = cm.allNetworks
        for (network in networks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                // Still allow if it is clearly Wi-Fi and has a private IPv4.
            }
            val lp = cm.getLinkProperties(network) ?: continue
            val ip = firstPrivateIpv4(lp) ?: continue
            return LanEndpoint(ip, network)
        }
        // Fallback: interface scan for wlan*
        val ip = findWlanIpv4() ?: return null
        return LanEndpoint(ip, cm.activeNetwork)
    }

    fun findWifiNetwork(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                return network
            }
        }
        return null
    }

    private fun firstPrivateIpv4(lp: LinkProperties): String? {
        for (addr in lp.linkAddresses) {
            val a = addr.address
            if (a is Inet4Address && !a.isLoopbackAddress) {
                val ip = a.hostAddress ?: continue
                if (isLikelyLan(ip)) return ip
            }
        }
        return null
    }

    private fun findWlanIpv4(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        for (nif in interfaces) {
            if (!nif.isUp || nif.isLoopback) continue
            val name = nif.name.lowercase()
            if (!(name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap"))) continue
            val addresses = nif.inetAddresses
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (isLikelyLan(ip)) return ip
                }
            }
        }
        return null
    }

    fun isLikelyLan(ip: String): Boolean {
        return ip.startsWith("10.") ||
            ip.startsWith("192.168.") ||
            ip.matches(Regex("""^172\.(1[6-9]|2\d|3[0-1])\."""))
    }
}
