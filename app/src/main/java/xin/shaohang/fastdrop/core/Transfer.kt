package xin.shaohang.fastdrop.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import xin.shaohang.fastdrop.core.Link.Type

class OutgoingFile(val name: String, val mime: String, val size: Long, val open: () -> InputStream)

/** A file being received. Exactly one of [commit] or [discard] is called. */
interface IncomingFile {
    val stream: OutputStream
    fun commit(bytes: Long)
    fun discard()
}

fun interface FileSink {
    fun create(name: String, mime: String): IncomingFile
}

data class Progress(
    val index: Int,
    val count: Int,
    val name: String,
    val transferred: Long,
    val total: Long,
    val bytesPerSecond: Long = 0,
) {
    val fraction: Float get() = if (total > 0) (transferred.toFloat() / total).coerceIn(0f, 1f) else 0f
}

class Hello(val token: ByteArray, val name: String)

class Offer(val count: Int, val totalBytes: Long, val senderName: String)

class PeerCancelledException : IOException("对方已取消传输")

/** This phone could not store a file; the connection is not to blame. */
class StorageException(cause: Throwable) : IOException(
    if (cause.message?.contains("ENOSPC") == true) "存储空间不足" else "无法保存文件，请检查存储权限和剩余空间",
    cause,
)

private inline fun <T> storing(block: () -> T): T =
    try {
        block()
    } catch (e: Exception) {
        throw StorageException(e)
    }

class RejectedException(reason: String) : IOException(reason)

class UnreadableFileException(name: String) : IOException("无法读取「$name」，它可能已被移动或删除")

object Transfer {
    fun readHello(link: Link): Hello {
        val frame = link.read()
        if (frame.type != Type.HELLO) throw ProtocolException("握手失败")
        val reader = frame.reader()
        val token = ByteArray(Invite.TOKEN_BYTES).also { reader.readFully(it) }
        return Hello(token, reader.readUTF())
    }

    fun tokenMatches(expected: ByteArray, actual: ByteArray) = MessageDigest.isEqual(expected, actual)

    /** Sent as soon as a hello is valid, before any human has to approve it. */
    fun acknowledge(link: Link) {
        link.write(Type.SEEN)
    }

    fun reject(link: Link, reason: String) {
        link.write(Type.REJECT) { writeUTF(reason) }
    }

    fun send(
        link: Link,
        senderName: String,
        files: List<OutgoingFile>,
        cancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ) {
        // Unknown sizes (-1) count as zero; the bar is then approximate.
        val total = files.sumOf { it.size.coerceAtLeast(0) }
        link.write(Type.ACCEPT) {
            writeInt(files.size)
            writeLong(total)
            writeUTF(senderName)
        }
        val buffer = ByteArray(Link.MAX_PAYLOAD)
        var sent = 0L
        files.forEachIndexed { index, file ->
            link.write(Type.FILE) {
                writeUTF(FileNames.sanitize(file.name))
                writeUTF(file.mime)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            file.open().use { source ->
                while (true) {
                    if (cancelled()) {
                        link.write(Type.CANCEL)
                        throw PeerCancelledException()
                    }
                    // Mid-file the receiver only speaks to call it off.
                    if (link.hasIncoming()) {
                        if (link.read().type == Type.CANCEL) throw PeerCancelledException()
                        throw ProtocolException("传输顺序异常")
                    }
                    val read = source.read(buffer)
                    if (read < 0) break
                    link.write(Type.CHUNK, buffer, read)
                    digest.update(buffer, 0, read)
                    sent += read
                    onProgress(Progress(index, files.size, file.name, sent, total))
                }
            }
            link.write(Type.END, digest.digest())
            val ack = link.read()
            if (ack.type == Type.CANCEL) throw PeerCancelledException()
            if (ack.type != Type.ACK || !ack.reader().readBoolean()) {
                throw ProtocolException("对方未能保存「${file.name}」")
            }
        }
        link.write(Type.DONE)
        // The caller drops the hotspot next, so wait for DONE to arrive. Every file is
        // already acknowledged, hence a missing reply is not a failure.
        runCatching {
            link.timeout(5_000)
            link.read()
        }
    }

    /**
     * Introduces this device and waits for the sender to accept. A real sender
     * answers at once, so a proxy that merely accepted the TCP connection is
     * given up on after [replyTimeoutMs] instead of after the approval wait.
     */
    fun greet(
        link: Link,
        token: ByteArray,
        name: String,
        replyTimeoutMs: Int = 4_000,
        approvalTimeoutMs: Int = 60_000,
    ): Offer {
        link.write(Type.HELLO) {
            write(token)
            writeUTF(name)
        }
        link.timeout(replyTimeoutMs)
        var reply = link.read()
        if (reply.type == Type.SEEN) {
            link.timeout(approvalTimeoutMs)
            reply = link.read()
        }
        return when (reply.type) {
            Type.ACCEPT -> reply.reader().let { Offer(it.readInt(), it.readLong(), it.readUTF()) }
            Type.REJECT -> throw RejectedException(reply.reader().readUTF())
            else -> throw ProtocolException("握手失败")
        }
    }

    fun receive(
        link: Link,
        offer: Offer,
        sink: FileSink,
        cancelled: () -> Boolean,
        onProgress: (Progress) -> Unit,
    ) {
        var received = 0L
        repeat(offer.count) { index ->
            val header = link.read()
            if (header.type == Type.CANCEL) throw PeerCancelledException()
            if (header.type != Type.FILE) throw ProtocolException("传输顺序异常")
            val reader = header.reader()
            val name = FileNames.sanitize(reader.readUTF())
            val mime = reader.readUTF()

            val target = storing { sink.create(name, mime) }
            var committed = false
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                while (true) {
                    if (cancelled()) {
                        link.write(Type.CANCEL)
                        link.drain(1_000)
                        throw PeerCancelledException()
                    }
                    val frame = link.read()
                    when (frame.type) {
                        Type.CHUNK -> {
                            storing { target.stream.write(frame.payload) }
                            digest.update(frame.payload)
                            bytes += frame.payload.size
                            received += frame.payload.size
                            onProgress(Progress(index, offer.count, name, received, offer.totalBytes))
                        }
                        Type.END -> {
                            val ok = MessageDigest.isEqual(frame.payload, digest.digest())
                            if (ok) {
                                storing {
                                    target.stream.close()
                                    target.commit(bytes)
                                }
                                committed = true
                            }
                            link.write(Type.ACK) { writeBoolean(ok) }
                            if (!ok) throw ProtocolException("「$name」校验失败")
                            break
                        }
                        Type.CANCEL -> throw PeerCancelledException()
                        else -> throw ProtocolException("传输顺序异常")
                    }
                }
            } finally {
                if (!committed) {
                    runCatching { target.stream.close() }
                    target.discard()
                }
            }
        }
        if (link.read().type != Type.DONE) throw ProtocolException("传输未正常结束")
        runCatching { link.write(Type.ACK) }
    }
}

/** Fills in speed and drops updates that arrive faster than the UI needs. */
class ProgressThrottle(
    private val intervalMs: Long = 150,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val publish: (Progress) -> Unit,
) {
    private var lastTime = now()
    private var lastBytes = 0L
    private var speed = 0L

    fun offer(progress: Progress) {
        val time = now()
        val elapsed = time - lastTime
        val finished = progress.total > 0 && progress.transferred >= progress.total
        if (elapsed < intervalMs && !finished) return
        if (elapsed > 0) {
            val instant = (progress.transferred - lastBytes) * 1000 / elapsed
            speed = if (speed == 0L) instant else (speed * 2 + instant) / 3
        }
        lastTime = time
        lastBytes = progress.transferred
        publish(progress.copy(bytesPerSecond = speed))
    }
}
