package xin.shaohang.fastdrop.net

import java.net.Inet4Address
import java.net.NetworkInterface

object HostAddressFinder {
    fun findHotspotIpv4(preferredPrefixes: List<String> = listOf("192.168.43.", "192.168.49.", "192.168.137.", "192.168.")): String? {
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
}
