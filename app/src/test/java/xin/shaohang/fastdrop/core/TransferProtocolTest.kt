package xin.shaohang.fastdrop.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class TransferProtocolTest {
    @Test
    fun frameRoundTrip() {
        val payload = "hello-面对面".toByteArray()
        val out = ByteArrayOutputStream()
        TransferProtocol.writeFrame(out, TransferProtocol.TYPE_HELLO, payload)
        val frame = TransferProtocol.readFrame(ByteArrayInputStream(out.toByteArray()))
        assertEquals(TransferProtocol.TYPE_HELLO, frame.type)
        assertArrayEquals(payload, frame.payload)
    }

    @Test
    fun helloAndMetaCodec() {
        val token = QrPayload.randomToken()
        val hello = TransferProtocol.decodeHello(TransferProtocol.encodeHello(TransferProtocol.Hello(token)))
        assertArrayEquals(token, hello.token)

        val ok = TransferProtocol.decodeHelloOk(
            TransferProtocol.encodeHelloOk(TransferProtocol.HelloOk(3, 9_000_000_000L)),
        )
        assertEquals(3, ok.fileCount)
        assertEquals(9_000_000_000L, ok.totalBytes)

        val meta = TransferProtocol.FileMeta(1, 12345678901L, "假期视频.mp4", "video/mp4")
        val decoded = TransferProtocol.decodeFileMeta(TransferProtocol.encodeFileMeta(meta))
        assertEquals(meta, decoded)
    }

    @Test
    fun hashAndAckCodec() {
        val digest = Checksums.sha256("abc".toByteArray())
        val hash = TransferProtocol.decodeFileHash(
            TransferProtocol.encodeFileHash(TransferProtocol.FileHash(2, digest)),
        )
        assertEquals(2, hash.index)
        assertArrayEquals(digest, hash.sha256)

        val ack = TransferProtocol.decodeFileAck(
            TransferProtocol.encodeFileAck(TransferProtocol.FileAck(2, true)),
        )
        assertEquals(2, ack.index)
        assertTrue(ack.ok)
        assertFalse(TransferProtocol.decodeFileAck(TransferProtocol.encodeFileAck(TransferProtocol.FileAck(0, false))).ok)
    }

    @Test
    fun sha256KnownVectorAndStreamingMatch() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Checksums.sha256Hex("abc".toByteArray()),
        )
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val streamed = Checksums.sha256(ByteArrayInputStream(data))
        assertArrayEquals(Checksums.sha256(data), streamed)
        assertTrue(Checksums.matches(streamed, Checksums.sha256(data)))
    }

    @Test
    fun sanitizeRejectsPathTraversal() {
        assertEquals("passwd", TransferProtocol.sanitizeFileName("../../etc/passwd"))
        assertEquals("b.txt", TransferProtocol.sanitizeFileName("a/b.txt"))
        assertEquals("file", TransferProtocol.sanitizeFileName("..."))
    }

    @Test
    fun copyExactVerifiesSize() {
        val data = ByteArray(10_000) { 7 }
        val digest = Checksums.sha256()
        val output = ByteArrayOutputStream()
        val copied = TransferProtocol.copyExact(
            input = ByteArrayInputStream(data),
            output = output,
            size = data.size.toLong(),
            digest = digest,
            onBytes = {},
            cancelled = { false },
        )
        assertEquals(data.size.toLong(), copied)
        assertArrayEquals(data, output.toByteArray())
        assertArrayEquals(Checksums.sha256(data), digest.digest())
    }

    @Test
    fun fileChecksumFromDisk() {
        val file = File.createTempFile("fastdrop", ".bin")
        file.writeBytes(ByteArray(4096) { it.toByte() })
        file.inputStream().use { stream ->
            assertArrayEquals(Checksums.sha256(file.readBytes()), Checksums.sha256(stream))
        }
        file.delete()
    }
}
