package xin.shaohang.fastdrop.net

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xin.shaohang.fastdrop.core.RejectedException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

class ConnectorTest {
    /** Only loopback is dialled for real, so a VPN or proxy on the build machine has no say. */
    private class LoopbackOnly(private val redirectTo: Int? = null, private val delayMs: Long = 0) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val target = endpoint as InetSocketAddress
                if (target.hostString != "127.0.0.1") throw IOException("unreachable")
                Thread.sleep(delayMs)
                super.connect(InetSocketAddress(target.hostString, redirectTo ?: target.port), timeout)
            }
        }

        override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
            throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int) =
            throw UnsupportedOperationException()
    }

    private val factories = listOf(LoopbackOnly(), LoopbackOnly())

    @Test
    fun picksTheReachableHost() = runBlocking {
        ServerSocket(0).use { server ->
            val socket = Connector.connect(listOf("192.0.2.1", "127.0.0.1"), server.localPort, factories, 2_000) { it }!!
            assertEquals("127.0.0.1", socket.inetAddress.hostAddress)
            assertTrue(socket.isConnected && !socket.isClosed)
            socket.close()
        }
    }

    @Test
    fun returnsNullWhenNothingAnswers() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        assertNull(Connector.connect(listOf("127.0.0.1"), port, factories, 1_000) { it })
        assertNull(Connector.connect(emptyList(), port, factories, 1_000) { it })
    }

    @Test
    fun aProxyThatSwallowsOneRouteDoesNotHideTheOthers() = runBlocking {
        ServerSocket(0).use { peer ->
            ServerSocket(0).use { proxy ->
                // Answers TCP at once for any address, then never says anything.
                val proxied = LoopbackOnly(redirectTo = proxy.localPort)
                val direct = LoopbackOnly(delayMs = 200)
                val tried = mutableListOf<Int>()
                val port = Connector.connect(listOf("127.0.0.1"), peer.localPort, listOf(proxied, direct), 2_000) {
                    tried += it.port
                    if (it.port != peer.localPort) throw IOException("no reply")
                    it.port.also { _ -> it.close() }
                }
                assertEquals(peer.localPort, port)
                assertEquals(listOf(proxy.localPort, peer.localPort), tried)
            }
        }
    }

    @Test
    fun aRejectionEndsTheSearch() {
        ServerSocket(0).use { server ->
            var handshakes = 0
            assertThrows(RejectedException::class.java) {
                runBlocking {
                    Connector.connect(listOf("127.0.0.1"), server.localPort, factories, 2_000) {
                        handshakes++
                        throw RejectedException("no")
                    }
                }
            }
            assertEquals(1, handshakes)
        }
    }

    @Test
    fun cancellationClosesABlockedAccept() = runBlocking {
        val server = ServerSocket(0)
        val job = launch { blockingIo(server) { server.accept() } }
        delay(100)
        withTimeout(3_000) { job.cancelAndJoin() }
        assertTrue(server.isClosed)
    }

    @Test
    fun blockingIoReportsTheRealFailureAndKeepsTheResourceOpen() = runBlocking {
        ServerSocket(0).use { server ->
            val error = runCatching { blockingIo(server) { throw IOException("boom") } }.exceptionOrNull()
            assertEquals("boom", error?.message)
            assertTrue(!server.isClosed)
        }
    }
}
