package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class TransferTest {
    private class MemorySink : FileSink {
        val committed = LinkedHashMap<String, ByteArray>()
        val discarded = mutableListOf<String>()

        override fun create(name: String, mime: String) = object : IncomingFile {
            override val stream = ByteArrayOutputStream()
            override fun commit(bytes: Long) {
                committed[name] = stream.toByteArray()
            }

            override fun discard() {
                discarded += name
            }
        }
    }

    private fun file(name: String, data: ByteArray, size: Long = data.size.toLong()) =
        OutgoingFile(name, "application/octet-stream", size) { ByteArrayInputStream(data) }

    /** Runs [sender] and [receiver] over a real loopback connection. */
    private fun <S, R> connected(sender: (Link) -> S, receiver: (Link) -> R): Pair<Result<S>, Result<R>> {
        val executor = Executors.newSingleThreadExecutor()
        ServerSocket(0).use { server ->
            val sending = executor.submit<Result<S>> {
                Link(server.accept()).use { link ->
                    link.timeout(5_000)
                    runCatching { sender(link) }
                }
            }
            val received = Link(Socket("127.0.0.1", server.localPort)).use { link ->
                link.timeout(5_000)
                runCatching { receiver(link) }
            }
            val sent = sending.get(10, TimeUnit.SECONDS)
            executor.shutdown()
            return sent to received
        }
    }

    private fun send(
        files: List<OutgoingFile>,
        cancelled: () -> Boolean = { false },
    ): (Link) -> Unit = { link ->
        Transfer.readHello(link)
        Transfer.acknowledge(link)
        Transfer.send(link, "发送方", files, cancelled) {}
    }

    private fun receive(sink: MemorySink, cancelled: () -> Boolean = { false }): (Link) -> Unit = { link ->
        val offer = Transfer.greet(link, Invite.newToken(), "测试机")
        assertEquals("发送方", offer.senderName)
        Transfer.receive(link, offer, sink, cancelled) {}
    }

    @Test
    fun deliversSeveralFilesIncludingEmptyAndUnknownSize() {
        val big = Random(1).nextBytes(700_000)
        val sink = MemorySink()
        val (sent, received) = connected(
            send(listOf(file("大.bin", big), file("empty", ByteArray(0)), file("stream", big, size = -1))),
            receive(sink),
        )
        sent.getOrThrow()
        received.getOrThrow()
        assertEquals(listOf("大.bin", "empty", "stream"), sink.committed.keys.toList())
        assertArrayEquals(big, sink.committed["大.bin"])
        assertArrayEquals(big, sink.committed["stream"])
        assertEquals(0, sink.committed["empty"]!!.size)
        assertTrue(sink.discarded.isEmpty())
    }

    @Test
    fun helloCarriesTokenAndName() {
        val token = Invite.newToken()
        val (hello, _) = connected(
            { link ->
                Transfer.readHello(link).also { Transfer.reject(link, "不行") }
            },
            { link -> Transfer.greet(link, token, "小明的手机") },
        )
        assertArrayEquals(token, hello.getOrThrow().token)
        assertEquals("小明的手机", hello.getOrThrow().name)
    }

    @Test
    fun rejectionReachesTheReceiverWithItsReason() {
        val (_, received) = connected(
            { link ->
                Transfer.readHello(link)
                Transfer.reject(link, "对方没有同意接收请求")
            },
            { link -> Transfer.greet(link, Invite.newToken(), "n") },
        )
        val error = received.exceptionOrNull()
        assertTrue(error is RejectedException)
        assertEquals("对方没有同意接收请求", error!!.message)
    }

    @Test
    fun aListenerThatNeverRepliesIsAbandonedQuickly() {
        ServerSocket(0).use { silent ->
            Link(Socket("127.0.0.1", silent.localPort)).use { link ->
                val started = System.nanoTime()
                assertThrows(java.net.SocketTimeoutException::class.java) {
                    Transfer.greet(link, Invite.newToken(), "n", replyTimeoutMs = 300)
                }
                assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
            }
        }
    }

    @Test
    fun approvalMayTakeLongerThanTheReplyTimeout() {
        val sink = MemorySink()
        val (_, received) = connected(
            { link ->
                Transfer.readHello(link)
                Transfer.acknowledge(link)
                Thread.sleep(600)
                Transfer.send(link, "发送方", listOf(file("a", byteArrayOf(1))), { false }) {}
            },
            { link ->
                val offer = Transfer.greet(link, Invite.newToken(), "n", replyTimeoutMs = 200)
                Transfer.receive(link, offer, sink, { false }) {}
            },
        )
        received.getOrThrow()
        assertEquals(listOf("a"), sink.committed.keys.toList())
    }

    @Test
    fun senderCancellingMidFileLeavesNoPartialFile() {
        var chunks = 0
        val sink = MemorySink()
        val (_, received) = connected(
            send(listOf(file("big", ByteArray(500_000))), cancelled = { ++chunks > 2 }),
            receive(sink),
        )
        assertTrue(received.exceptionOrNull() is PeerCancelledException)
        assertEquals(listOf("big"), sink.discarded)
        assertTrue(sink.committed.isEmpty())
    }

    @Test
    fun receiverCancellingFailsTheSenderAndDiscards() {
        var chunks = 0
        val sink = MemorySink()
        val (sent, received) = connected(
            send(listOf(file("big", ByteArray(40_000_000)))),
            receive(sink, cancelled = { ++chunks > 2 }),
        )
        assertTrue("sender saw ${sent.exceptionOrNull()}", sent.exceptionOrNull() is PeerCancelledException)
        assertTrue(received.exceptionOrNull() is PeerCancelledException)
        assertEquals(listOf("big"), sink.discarded)
    }

    @Test
    fun corruptedContentIsDiscarded() {
        val sink = MemorySink()
        val (sent, received) = connected(
            { link ->
                Transfer.readHello(link)
                link.write(Link.Type.ACCEPT) {
                    writeInt(1)
                    writeLong(3)
                    writeUTF("发送方")
                }
                link.write(Link.Type.FILE) {
                    writeUTF("x")
                    writeUTF("text/plain")
                }
                link.write(Link.Type.CHUNK, byteArrayOf(1, 2, 3))
                link.write(Link.Type.END, ByteArray(32))
                link.read().reader().readBoolean()
            },
            receive(sink),
        )
        assertEquals(false, sent.getOrThrow())
        assertTrue(received.exceptionOrNull() is ProtocolException)
        assertEquals(listOf("x"), sink.discarded)
    }

    @Test
    fun aFailingDiskIsNotReportedAsALostConnection() {
        fun failing(message: String) = FileSink { _, _ ->
            object : IncomingFile {
                override val stream = object : OutputStream() {
                    override fun write(b: Int) = throw IOException(message)
                }

                override fun commit(bytes: Long) = Unit
                override fun discard() = Unit
            }
        }
        for ((cause, shown) in listOf("write failed: ENOSPC" to "存储空间不足", "EACCES" to "无法保存文件，请检查存储权限和剩余空间")) {
            val (_, received) = connected(send(listOf(file("a", ByteArray(10)))), { link ->
                val offer = Transfer.greet(link, Invite.newToken(), "n")
                Transfer.receive(link, offer, failing(cause), { false }) {}
            })
            val error = received.exceptionOrNull()
            assertTrue(error is StorageException)
            assertEquals(shown, error!!.message)
        }
    }

    @Test
    fun aWaitingPeerHangingUpIsNoticedWithoutLosingData() {
        ServerSocket(0).use { server ->
            val client = Socket("127.0.0.1", server.localPort)
            Link(server.accept()).use { link ->
                val other = Link(client)
                assertFalse(link.peerClosed(100))
                other.write(Link.Type.SEEN)
                assertFalse(link.peerClosed(1_000))
                assertEquals(Link.Type.SEEN, link.read().type)
                other.close()
                assertTrue(link.peerClosed(1_000))
            }
        }
    }

    @Test
    fun peerFileNameCannotEscapeTheFolder() {
        val sink = MemorySink()
        connected(send(listOf(file("../../evil", byteArrayOf(1)))), receive(sink)).second.getOrThrow()
        assertEquals(listOf("evil"), sink.committed.keys.toList())
    }

    @Test
    fun rejectsGarbageFromStrangers() {
        ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use { stranger ->
                stranger.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
                Link(server.accept()).use { link ->
                    assertThrows(ProtocolException::class.java) { Transfer.readHello(link) }
                }
            }
        }
    }

    @Test
    fun throttleLimitsUpdatesButReportsCompletion() {
        var time = 0L
        val published = mutableListOf<Progress>()
        val throttle = ProgressThrottle(intervalMs = 100, now = { time }) { published += it }
        fun offer(at: Long, bytes: Long) {
            time = at
            throttle.offer(Progress(0, 1, "f", bytes, 1_000))
        }
        offer(10, 100)
        offer(200, 500)
        offer(210, 1_000)
        assertEquals(listOf(500L, 1_000L), published.map { it.transferred })
        assertEquals(2_500L, published.first().bytesPerSecond)
    }
}
