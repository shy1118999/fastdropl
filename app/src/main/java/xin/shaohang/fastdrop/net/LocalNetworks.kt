package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import xin.shaohang.fastdrop.core.Invite
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.net.SocketFactory

object LocalNetworks {
    /** Mobile data and tunnels are never reachable by a phone standing next to us. */
    private val UNREACHABLE = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "dummy", "v4-")

    /** Private IPv4 addresses a nearby peer could dial: Wi-Fi, own hotspot, ethernet. */
    fun ipv4Addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { nif -> nif.isUp && !nif.isLoopback && UNREACHABLE.none { nif.name.startsWith(it) } }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
            .take(Invite.MAX_HOSTS)
    }.getOrDefault(emptyList())

    private fun manager(context: Context) =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Suppress("DEPRECATION")
    fun wifiNetworks(context: Context): List<Network> {
        val cm = manager(context)
        return cm.allNetworks.filter {
            val caps = cm.getNetworkCapabilities(it) ?: return@filter false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    /**
     * Ways to dial a LAN peer: pinned to Wi-Fi (so mobile data or a VPN cannot
     * steal the route) and the default route (hotspot hosts have no Wi-Fi [Network]).
     */
    fun factories(context: Context): List<SocketFactory> =
        wifiNetworks(context).map { it.socketFactory } + SocketFactory.getDefault()

    @Suppress("DEPRECATION")
    fun isVpnActive(context: Context): Boolean {
        val cm = manager(context)
        return cm.allNetworks.any {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }
}
