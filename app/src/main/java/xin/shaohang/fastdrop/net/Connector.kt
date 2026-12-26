package xin.shaohang.fastdrop.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import xin.shaohang.fastdrop.core.RejectedException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory

object Connector {
    private class Route(val host: String, val factory: SocketFactory)

    private class Connected(val socket: Socket, val route: Route)

    /**
     * Dials every host through every factory and returns the first result of
     * [handshake]; its socket stays open. Returns null when no route works.
     *
     * An [IOException] from the handshake rules out that host through that factory
     * only: a proxy or VPN may answer on one while another reaches the real peer.
     * A [RejectedException] is the peer's own answer and ends the search.
     */
    suspend fun <T> connect(
        hosts: List<String>,
        port: Int,
        factories: List<SocketFactory>,
        timeoutMs: Int,
        handshake: suspend (Socket) -> T,
    ): T? {
        var routes = hosts.distinct().flatMap { host -> factories.map { Route(host, it) } }
        while (routes.isNotEmpty()) {
            val connected = race(routes, port, timeoutMs) ?: return null
            var succeeded = false
            try {
                val result = handshake(connected.socket)
                succeeded = true
                return result
            } catch (e: RejectedException) {
                throw e
            } catch (_: IOException) {
                routes = routes - connected.route
            } finally {
                if (!succeeded) runCatching { connected.socket.close() }
            }
        }
        return null
    }

    /** The first TCP connection wins; null when none succeeds within [timeoutMs]. */
    private suspend fun race(routes: List<Route>, port: Int, timeoutMs: Int): Connected? = coroutineScope {
        val attempts = routes.mapNotNull { route ->
            runCatching { route to route.factory.createSocket() }.getOrNull()
        }
        val winner = AtomicReference<Connected?>(null)
        fun closeLosers() = attempts.forEach { (_, socket) ->
            if (socket !== winner.get()?.socket) runCatching { socket.close() }
        }
        try {
            attempts.map { (route, socket) ->
                async(Dispatchers.IO) {
                    try {
                        socket.connect(InetSocketAddress(route.host, port), timeoutMs)
                        if (winner.compareAndSet(null, Connected(socket, route))) closeLosers()
                    } catch (_: IOException) {
                        // Unreachable candidate, or closed because another one won.
                    }
                }
            }.awaitAll()
        } catch (e: CancellationException) {
            winner.set(null)
            closeLosers()
            throw e
        }
        closeLosers()
        winner.get()
    }
}
