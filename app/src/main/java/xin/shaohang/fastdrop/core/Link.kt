package xin.shaohang.fastdrop.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException

class ProtocolException(message: String) : IOException(message)

/** One framed connection: magic(4) | type(1) | length(4) | payload. */
class Link(private val socket: Socket) : Closeable {
    class Frame(val type: Type, val payload: ByteArray) {
        fun reader() = DataInputStream(ByteArrayInputStream(payload))
    }

    enum class Type { HELLO, SEEN, ACCEPT, REJECT, FILE, CHUNK, END, ACK, DONE, CANCEL }

    private val input = DataInputStream(BufferedInputStream(socket.getInputStream(), BUFFER))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER))

    init {
        socket.tcpNoDelay = true
    }

    fun timeout(millis: Int) {
        socket.soTimeout = millis
    }

    /** Chunks stay buffered; every other frame is flushed because the peer is waiting for it. */
    fun write(type: Type, payload: ByteArray = EMPTY, length: Int = payload.size) {
        output.writeInt(MAGIC)
        output.writeByte(type.ordinal)
        output.writeInt(length)
        output.write(payload, 0, length)
        if (type != Type.CHUNK) output.flush()
    }

    fun write(type: Type, build: DataOutputStream.() -> Unit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).build()
        write(type, bytes.toByteArray())
    }

    fun read(): Frame {
        if (input.readInt() != MAGIC) throw ProtocolException("对方发来的数据无法识别")
        val type = Type.entries.getOrNull(input.readUnsignedByte())
            ?: throw ProtocolException("对方版本不兼容")
        val length = input.readInt()
        if (length !in 0..MAX_PAYLOAD) throw ProtocolException("数据长度异常")
        return Frame(type, ByteArray(length).also { input.readFully(it) })
    }

    /** True when a frame, or part of one, is waiting to be read. */
    fun hasIncoming(): Boolean = input.available() > 0

    /**
     * True once the peer has hung up. Waits up to [millis] and consumes nothing,
     * so it suits the moments when the peer owes us nothing.
     */
    fun peerClosed(millis: Int): Boolean {
        socket.soTimeout = millis
        return try {
            input.mark(1)
            val next = input.read()
            input.reset()
            next < 0
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        }
    }

    /**
     * Keeps reading until the peer hangs up. Closing with unread data resets the
     * connection, which can destroy the last frame we sent.
     */
    fun drain(millis: Int) {
        runCatching {
            socket.soTimeout = millis
            val deadline = System.nanoTime() + millis * 1_000_000L
            val scratch = ByteArray(MAX_PAYLOAD)
            while (System.nanoTime() < deadline && input.read(scratch) >= 0) Unit
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        private const val MAGIC = 0x46443330 // "FD30"
        private const val BUFFER = 128 * 1024
        const val MAX_PAYLOAD = 64 * 1024
        private val EMPTY = ByteArray(0)
    }
}
