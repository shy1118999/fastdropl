package xin.shaohang.fastdrop.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Binary framed protocol for local TCP transfer.
 *
 * Frame: magic(4) | type(1) | length(4) | payload
 * File bodies with known size are streamed as raw bytes after FILE_META,
 * then FILE_HASH carries the SHA-256 digest.
 */
object TransferProtocol {
    const val MAGIC = 0x46443130 // FD10
    const val MAX_FRAME = 2 * 1024 * 1024
    const val STREAM_BUFFER = 256 * 1024

    const val TYPE_HELLO: Byte = 1
    const val TYPE_HELLO_OK: Byte = 2
    const val TYPE_HELLO_FAIL: Byte = 3
    const val TYPE_FILE_META: Byte = 4
    const val TYPE_FILE_HASH: Byte = 5
    const val TYPE_FILE_ACK: Byte = 6
    const val TYPE_ALL_DONE: Byte = 7
    const val TYPE_CANCEL: Byte = 8
    const val TYPE_ERROR: Byte = 9
    const val TYPE_CHUNK: Byte = 10

    data class Frame(val type: Byte, val payload: ByteArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Frame) return false
            return type == other.type && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int = 31 * type.toInt() + payload.contentHashCode()
    }

    data class Hello(val token: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Hello && token.contentEquals(other.token)

        override fun hashCode(): Int = token.contentHashCode()
    }

    data class HelloOk(val fileCount: Int, val totalBytes: Long)

    data class FileMeta(
        val index: Int,
        val size: Long,
        val name: String,
        val mime: String,
    )

    data class FileHash(val index: Int, val sha256: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is FileHash && index == other.index && sha256.contentEquals(other.sha256)

        override fun hashCode(): Int = 31 * index + sha256.contentHashCode()
    }

    data class FileAck(val index: Int, val ok: Boolean)

    fun writeFrame(out: OutputStream, type: Byte, payload: ByteArray = ByteArray(0)) {
        require(payload.size <= MAX_FRAME) { "frame too large" }
        val dos = DataOutputStream(out)
        dos.writeInt(MAGIC)
        dos.writeByte(type.toInt())
        dos.writeInt(payload.size)
        if (payload.isNotEmpty()) dos.write(payload)
        dos.flush()
    }

    fun readFrame(input: InputStream): Frame {
        val dis = DataInputStream(input)
        val magic = try {
            dis.readInt()
        } catch (e: EOFException) {
            throw IOException("connection closed", e)
        }
        if (magic != MAGIC) throw IOException("bad magic")
        val type = dis.readByte()
        val length = dis.readInt()
        if (length < 0 || length > MAX_FRAME) throw IOException("bad frame length")
        val payload = ByteArray(length)
        if (length > 0) dis.readFully(payload)
        return Frame(type, payload)
    }

    fun encodeHello(hello: Hello): ByteArray {
        require(hello.token.size == QrPayload.TOKEN_BYTES)
        return hello.token.copyOf()
    }

    fun decodeHello(payload: ByteArray): Hello {
        require(payload.size == QrPayload.TOKEN_BYTES) { "bad hello" }
        return Hello(payload.copyOf())
    }

    fun encodeHelloOk(ok: HelloOk): ByteArray {
        val buf = ByteArray(12)
        writeInt(buf, 0, ok.fileCount)
        writeLong(buf, 4, ok.totalBytes)
        return buf
    }

    fun decodeHelloOk(payload: ByteArray): HelloOk {
        require(payload.size == 12) { "bad hello ok" }
        return HelloOk(readInt(payload, 0), readLong(payload, 4))
    }

    fun encodeFileMeta(meta: FileMeta): ByteArray {
        val name = meta.name.toByteArray(Charsets.UTF_8)
        val mime = meta.mime.toByteArray(Charsets.UTF_8)
        require(name.size <= 1024 && mime.size <= 256)
        val out = ByteArray(4 + 8 + 2 + name.size + 2 + mime.size)
        var o = 0
        writeInt(out, o, meta.index); o += 4
        writeLong(out, o, meta.size); o += 8
        writeShort(out, o, name.size); o += 2
        System.arraycopy(name, 0, out, o, name.size); o += name.size
        writeShort(out, o, mime.size); o += 2
        System.arraycopy(mime, 0, out, o, mime.size)
        return out
    }

    fun decodeFileMeta(payload: ByteArray): FileMeta {
        require(payload.size >= 16) { "bad file meta" }
        var o = 0
        val index = readInt(payload, o); o += 4
        val size = readLong(payload, o); o += 8
        val nameLen = readShort(payload, o); o += 2
        require(nameLen >= 0 && o + nameLen + 2 <= payload.size) { "bad name" }
        val name = String(payload, o, nameLen, Charsets.UTF_8); o += nameLen
        val mimeLen = readShort(payload, o); o += 2
        require(mimeLen >= 0 && o + mimeLen == payload.size) { "bad mime" }
        val mime = String(payload, o, mimeLen, Charsets.UTF_8)
        return FileMeta(index, size, name, mime)
    }

    fun encodeFileHash(hash: FileHash): ByteArray {
        require(hash.sha256.size == Checksums.SHA256_BYTES)
        val out = ByteArray(4 + Checksums.SHA256_BYTES)
        writeInt(out, 0, hash.index)
        System.arraycopy(hash.sha256, 0, out, 4, Checksums.SHA256_BYTES)
        return out
    }

    fun decodeFileHash(payload: ByteArray): FileHash {
        require(payload.size == 4 + Checksums.SHA256_BYTES) { "bad hash" }
        return FileHash(readInt(payload, 0), payload.copyOfRange(4, payload.size))
    }

    fun encodeFileAck(ack: FileAck): ByteArray {
        val out = ByteArray(5)
        writeInt(out, 0, ack.index)
        out[4] = if (ack.ok) 1 else 0
        return out
    }

    fun decodeFileAck(payload: ByteArray): FileAck {
        require(payload.size == 5) { "bad ack" }
        return FileAck(readInt(payload, 0), payload[4].toInt() != 0)
    }

    fun encodeUtf(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    fun decodeUtf(payload: ByteArray): String = String(payload, Charsets.UTF_8)

    fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = buildString(base.length.coerceAtLeast(1)) {
            for (ch in base) {
                when {
                    ch.isISOControl() || ch.code == 0x7F -> append('_')
                    ch == '/' || ch == '\\' || ch == ':' || ch == '*' ||
                        ch == '?' || ch == '"' || ch == '<' || ch == '>' ||
                        ch == '|' || ch == '\u0000' -> append('_')
                    else -> append(ch)
                }
            }
        }.trim().trim('.').trim()
        val normalized = when {
            cleaned.isBlank() ||
                cleaned == "." ||
                cleaned == ".." ||
                cleaned.all { it == '_' || it == '.' } -> "file"
            else -> cleaned
        }
        return normalized.take(180)
    }

    fun copyExact(
        input: InputStream,
        output: OutputStream,
        size: Long,
        digest: java.security.MessageDigest,
        onBytes: (Long) -> Unit,
        cancelled: () -> Boolean,
    ): Long {
        val buffer = ByteArray(STREAM_BUFFER)
        var remaining = size
        var copied = 0L
        while (remaining > 0) {
            if (cancelled()) throw TransferCancelledException()
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read < 0) throw IOException("unexpected eof")
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            remaining -= read
            copied += read
            onBytes(copied)
        }
        output.flush()
        return copied
    }

    private fun writeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 24).toByte()
        buf[offset + 1] = (value ushr 16).toByte()
        buf[offset + 2] = (value ushr 8).toByte()
        buf[offset + 3] = value.toByte()
    }

    private fun writeLong(buf: ByteArray, offset: Int, value: Long) {
        writeInt(buf, offset, (value ushr 32).toInt())
        writeInt(buf, offset + 4, value.toInt())
    }

    private fun writeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 8).toByte()
        buf[offset + 1] = value.toByte()
    }

    private fun readInt(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
    }

    private fun readLong(buf: ByteArray, offset: Int): Long {
        val hi = readInt(buf, offset).toLong() and 0xFFFFFFFFL
        val lo = readInt(buf, offset + 4).toLong() and 0xFFFFFFFFL
        return (hi shl 32) or lo
    }

    private fun readShort(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }
}

class TransferCancelledException : IOException("cancelled")

class TransferProtocolException(message: String) : IOException(message)
