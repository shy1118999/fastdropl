package xin.shaohang.fastdrop.net

import android.net.ConnectivityManager
import android.net.Network
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

object SocketBinder {
    fun createServer(hostIpv4: String): ServerSocket {
        val server = ServerSocket()
        server.reuseAddress = true
        // Bind explicitly to the hotspot / P2P interface so VPN default routes
        // cannot steal the listening socket.
        server.bind(InetSocketAddress(hostIpv4, 0))
        return server
    }

    /**
     * Opens a client socket that prefers [network] for VPN bypass.
     * Uses the network's socket factory when available, and falls back to a
     * plain socket + [Network.bindSocket] if the factory path fails.
     */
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
