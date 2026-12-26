package xin.shaohang.fastdrop.net

import android.net.ConnectivityManager
import android.net.Network
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

object SocketBinder {
    /**
     * @param hostIpv4 bind address; use null or "0.0.0.0" to listen on all interfaces (LAN mode).
     */
    fun createServer(hostIpv4: String?): ServerSocket {
        val server = ServerSocket()
        server.reuseAddress = true
        val bindHost = when {
            hostIpv4.isNullOrBlank() || hostIpv4 == "0.0.0.0" -> null
            else -> hostIpv4
        }
        if (bindHost == null) {
            server.bind(InetSocketAddress(0))
        } else {
            // Bind explicitly so VPN default routes cannot steal the listening socket.
            server.bind(InetSocketAddress(bindHost, 0))
        }
        return server
    }

    fun connect(
        network: Network?,
        host: String,
        port: Int,
        timeoutMs: Int = 20_000,
    ): Socket {
        val socket = if (network != null) {
            try {
                network.socketFactory.createSocket()
            } catch (_: Exception) {
                Socket().also { plain ->
                    try {
                        network.bindSocket(plain)
                    } catch (_: Exception) {
                    }
                }
            }
        } else {
            Socket()
        }
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.soTimeout = timeoutMs
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        return socket
    }

    fun bindProcess(connectivity: ConnectivityManager, network: Network?) {
        try {
            connectivity.bindProcessToNetwork(network)
        } catch (_: Exception) {
        }
    }
}
