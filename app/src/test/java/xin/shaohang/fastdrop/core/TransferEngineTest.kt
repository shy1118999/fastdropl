package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class TransferEngineTest {
    @Test
    fun loopbackTransferVerifiesChecksumAndContent() {
        val server = ServerSocket(0)
        val token = QrPayload.randomToken()
        val fileA = "照片-原图".toByteArray() + ByteArray(50_000) { (it % 97).toByte() }
        val fileB = ByteArray(12_345) { 3 }
        val received = mutableMapOf<String, ByteArrayOutputStream>()
        val saved = mutableListOf<String>()

        val executor = Executors.newSingleThreadExecutor()
        val sendFuture = executor.submit {
            server.accept().use { socket ->
                TransferEngine.send(
                    socket = socket,
                    token = token,
                    files = listOf(
                        OutgoingFile("DCIM/照片.jpg", "image/jpeg", fileA.size.toLong()) {
                            ByteArrayInputStream(fileA)
                        },
                        OutgoingFile("app.apk", "application/vnd.android.package-archive", fileB.size.toLong()) {
                            ByteArrayInputStream(fileB)
                        },
                    ),
                    cancelled = { false },
                    listener = {},
                )
            }
        }

        java.net.Socket("127.0.0.1", server.localPort).use { socket ->
            TransferEngine.receive(
                socket = socket,
                token = token,
                cancelled = { false },
                listener = {},
                sink = object : IncomingSink {
                    override fun openOutput(meta: TransferProtocol.FileMeta): OutputStream {
                        val out = ByteArrayOutputStream()
                        received[meta.name] = out
                        return out
                    }

                    override fun onFileSaved(
                        meta: TransferProtocol.FileMeta,
                        sha256: ByteArray,
                        bytes: Long,
                    ) {
                        saved += meta.name
                        val expected = if (meta.name.endsWith(".jpg")) fileA else fileB
                        assertArrayEquals(Checksums.sha256(expected), sha256)
                        assertEquals(expected.size.toLong(), bytes)
                    }

                    override fun onFileFailed(meta: TransferProtocol.FileMeta, reason: String) {
                        throw AssertionError(reason)
                    }
                },
            )
        }

        sendFuture.get(10, TimeUnit.SECONDS)
        executor.shutdownNow()
        server.close()

        assertEquals(listOf("照片.jpg", "app.apk"), saved)
        assertArrayEquals(fileA, received["照片.jpg"]!!.toByteArray())
        assertArrayEquals(fileB, received["app.apk"]!!.toByteArray())
    }

    @Test
    fun cancelDuringReceiveAbandonsPartialFile() {
        val server = ServerSocket(0)
        val token = QrPayload.randomToken()
        // Larger than STREAM_BUFFER so copyExact performs multiple reads and can observe cancel.
        val big = ByteArray(TransferProtocol.STREAM_BUFFER * 3) { 9 }
        val executor = Executors.newSingleThreadExecutor()
        val sendFuture = executor.submit {
            server.accept().use { socket ->
                try {
                    TransferEngine.send(
                        socket = socket,
                        token = token,
                        files = listOf(
                            OutgoingFile("big.bin", "application/octet-stream", big.size.toLong()) {
                                ByteArrayInputStream(big)
                            },
                        ),
                        cancelled = { false },
                        listener = {},
                    )
                } catch (_: Exception) {
                }
            }
        }

        var failed = false
        java.net.Socket("127.0.0.1", server.localPort).use { socket ->
            val cancelAfter = AtomicBoolean(false)
            try {
                TransferEngine.receive(
                    socket = socket,
                    token = token,
                    cancelled = { cancelAfter.get() },
                    listener = { progress ->
                        if (progress.fileBytes >= TransferProtocol.STREAM_BUFFER) {
                            cancelAfter.set(true)
                        }
                    },
                    sink = object : IncomingSink {
                        override fun openOutput(meta: TransferProtocol.FileMeta) = ByteArrayOutputStream()
                        override fun onFileSaved(meta: TransferProtocol.FileMeta, sha256: ByteArray, bytes: Long) {
                            throw AssertionError("should not save cancelled file")
                        }

                        override fun onFileFailed(meta: TransferProtocol.FileMeta, reason: String) {
                            failed = true
                        }
                    },
                )
                throw AssertionError("receiver should cancel")
            } catch (e: Exception) {
                assertTrue(
                    e is TransferCancelledException ||
                        e.message?.contains("cancel", ignoreCase = true) == true,
                )
            }
        }
        assertTrue(failed)
        sendFuture.get(15, TimeUnit.SECONDS)
        executor.shutdownNow()
        server.close()
    }

    @Test
    fun rejectsWrongToken() {
        val server = ServerSocket(0)
        val executor = Executors.newSingleThreadExecutor()
        val sendFuture = executor.submit {
            server.accept().use { socket ->
                try {
                    TransferEngine.send(
                        socket = socket,
                        token = QrPayload.randomToken(),
                        files = emptyList(),
                        cancelled = { false },
                        listener = {},
                    )
                    throw AssertionError("should fail")
                } catch (e: Exception) {
                    assertTrue(e.message?.contains("token") == true || e is TransferProtocolException)
                }
            }
        }
        java.net.Socket("127.0.0.1", server.localPort).use { socket ->
            try {
                TransferEngine.receive(
                    socket = socket,
                    token = QrPayload.randomToken(),
                    cancelled = { false },
                    listener = {},
                    sink = object : IncomingSink {
                        override fun openOutput(meta: TransferProtocol.FileMeta) = ByteArrayOutputStream()
                        override fun onFileSaved(meta: TransferProtocol.FileMeta, sha256: ByteArray, bytes: Long) = Unit
                        override fun onFileFailed(meta: TransferProtocol.FileMeta, reason: String) = Unit
                    },
                )
                throw AssertionError("receiver should fail")
            } catch (e: Exception) {
                assertTrue(e is TransferProtocolException || e.message?.contains("会话") == true)
            }
        }
        sendFuture.get(10, TimeUnit.SECONDS)
        executor.shutdownNow()
        server.close()
    }
}
