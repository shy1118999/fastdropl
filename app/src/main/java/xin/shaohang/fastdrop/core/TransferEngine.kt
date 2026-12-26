package xin.shaohang.fastdrop.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

data class OutgoingFile(
    val name: String,
    val mime: String,
    val size: Long,
    val openStream: () -> InputStream,
)

interface IncomingSink {
    fun openOutput(meta: TransferProtocol.FileMeta): OutputStream
    fun onFileSaved(meta: TransferProtocol.FileMeta, sha256: ByteArray, bytes: Long)
    fun onFileFailed(meta: TransferProtocol.FileMeta, reason: String)
}

data class TransferProgress(
    val fileIndex: Int,
    val fileCount: Int,
    val fileName: String,
    val fileBytes: Long,
    val fileSize: Long,
    val totalBytes: Long,
    val totalSize: Long,
    val bytesPerSecond: Double,
)

fun interface ProgressListener {
    fun onProgress(progress: TransferProgress)
}

object TransferEngine {
    fun send(
        socket: Socket,
        token: ByteArray,
        files: List<OutgoingFile>,
        cancelled: () -> Boolean,
        listener: ProgressListener,
    ) {
        socket.tcpNoDelay = true
        socket.soTimeout = 60_000
        val input = BufferedInputStream(socket.getInputStream(), TransferProtocol.STREAM_BUFFER)
        val output = BufferedOutputStream(socket.getOutputStream(), TransferProtocol.STREAM_BUFFER)

        val hello = TransferProtocol.readFrame(input)
        if (hello.type == TransferProtocol.TYPE_CANCEL) throw TransferCancelledException()
        if (hello.type != TransferProtocol.TYPE_HELLO) {
            throw TransferProtocolException("expected hello")
        }
        val peer = TransferProtocol.decodeHello(hello.payload)
        if (!Bytes.constantTimeEquals(peer.token, token)) {
            TransferProtocol.writeFrame(
                output,
                TransferProtocol.TYPE_HELLO_FAIL,
                TransferProtocol.encodeUtf("会话校验失败"),
            )
            throw TransferProtocolException("token mismatch")
        }

        val totalSize = files.sumOf { it.size.coerceAtLeast(0L) }
        TransferProtocol.writeFrame(
            output,
            TransferProtocol.TYPE_HELLO_OK,
            TransferProtocol.encodeHelloOk(TransferProtocol.HelloOk(files.size, totalSize)),
        )

        val speed = SpeedMeter()
        var transferredTotal = 0L
        files.forEachIndexed { index, file ->
            if (cancelled()) {
                TransferProtocol.writeFrame(output, TransferProtocol.TYPE_CANCEL)
                throw TransferCancelledException()
            }
            val safeName = TransferProtocol.sanitizeFileName(file.name)
            val meta = TransferProtocol.FileMeta(index, file.size, safeName, file.mime.ifBlank { "application/octet-stream" })
            TransferProtocol.writeFrame(output, TransferProtocol.TYPE_FILE_META, TransferProtocol.encodeFileMeta(meta))

            val digest = Checksums.sha256()
            var fileCopied = 0L
            file.openStream().use { raw ->
                val stream = BufferedInputStream(raw, TransferProtocol.STREAM_BUFFER)
                if (file.size >= 0) {
                    TransferProtocol.copyExact(
                        input = stream,
                        output = output,
                        size = file.size,
                        digest = digest,
                        cancelled = cancelled,
                        onBytes = { copied ->
                            fileCopied = copied
                            val overall = transferredTotal + copied
                            listener.onProgress(
                                TransferProgress(
                                    fileIndex = index,
                                    fileCount = files.size,
                                    fileName = safeName,
                                    fileBytes = copied,
                                    fileSize = file.size,
                                    totalBytes = overall,
                                    totalSize = totalSize,
                                    bytesPerSecond = speed.update(overall),
                                ),
                            )
                        },
                    )
                } else {
                    val buffer = ByteArray(TransferProtocol.STREAM_BUFFER)
                    while (true) {
                        if (cancelled()) throw TransferCancelledException()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        TransferProtocol.writeFrame(output, TransferProtocol.TYPE_CHUNK, buffer.copyOf(read))
                        digest.update(buffer, 0, read)
                        fileCopied += read
                        val overall = transferredTotal + fileCopied
                        listener.onProgress(
                            TransferProgress(
                                fileIndex = index,
                                fileCount = files.size,
                                fileName = safeName,
                                fileBytes = fileCopied,
                                fileSize = fileCopied,
                                totalBytes = overall,
                                totalSize = totalSize.coerceAtLeast(overall),
                                bytesPerSecond = speed.update(overall),
                            ),
                        )
                    }
                    TransferProtocol.writeFrame(output, TransferProtocol.TYPE_CHUNK, ByteArray(0))
                }
            }

            val hash = digest.digest()
            TransferProtocol.writeFrame(
                output,
                TransferProtocol.TYPE_FILE_HASH,
                TransferProtocol.encodeFileHash(TransferProtocol.FileHash(index, hash)),
            )
            val ackFrame = TransferProtocol.readFrame(input)
            when (ackFrame.type) {
                TransferProtocol.TYPE_CANCEL -> throw TransferCancelledException()
                TransferProtocol.TYPE_FILE_ACK -> {
                    val ack = TransferProtocol.decodeFileAck(ackFrame.payload)
                    if (ack.index != index || !ack.ok) {
                        throw TransferProtocolException("对方校验失败：$safeName")
                    }
                }
                else -> throw TransferProtocolException("expected ack")
            }
            transferredTotal += fileCopied
        }

        TransferProtocol.writeFrame(output, TransferProtocol.TYPE_ALL_DONE)
        output.flush()
    }

    fun receive(
        socket: Socket,
        token: ByteArray,
        sink: IncomingSink,
        cancelled: () -> Boolean,
        listener: ProgressListener,
    ) {
        socket.tcpNoDelay = true
        socket.soTimeout = 60_000
        val input = BufferedInputStream(socket.getInputStream(), TransferProtocol.STREAM_BUFFER)
        val output = BufferedOutputStream(socket.getOutputStream(), TransferProtocol.STREAM_BUFFER)

        TransferProtocol.writeFrame(output, TransferProtocol.TYPE_HELLO, TransferProtocol.encodeHello(TransferProtocol.Hello(token)))
        val reply = TransferProtocol.readFrame(input)
        when (reply.type) {
            TransferProtocol.TYPE_CANCEL -> throw TransferCancelledException()
            TransferProtocol.TYPE_HELLO_FAIL -> throw TransferProtocolException(TransferProtocol.decodeUtf(reply.payload).ifBlank { "会话校验失败" })
            TransferProtocol.TYPE_HELLO_OK -> Unit
            else -> throw TransferProtocolException("handshake failed")
        }
        val helloOk = TransferProtocol.decodeHelloOk(reply.payload)
        val speed = SpeedMeter()
        var transferredTotal = 0L

        repeat(helloOk.fileCount) { expectedIndex ->
            if (cancelled()) {
                TransferProtocol.writeFrame(output, TransferProtocol.TYPE_CANCEL)
                throw TransferCancelledException()
            }
            val metaFrame = TransferProtocol.readFrame(input)
            when (metaFrame.type) {
                TransferProtocol.TYPE_CANCEL -> throw TransferCancelledException()
                TransferProtocol.TYPE_ERROR -> throw TransferProtocolException(TransferProtocol.decodeUtf(metaFrame.payload))
                TransferProtocol.TYPE_FILE_META -> Unit
                else -> throw TransferProtocolException("expected file meta")
            }
            val meta = TransferProtocol.decodeFileMeta(metaFrame.payload)
            if (meta.index != expectedIndex) throw TransferProtocolException("file order mismatch")

            val digest = Checksums.sha256()
            var fileCopied = 0L
            var writeFailed: String? = null
            var outputOpened = false
            val outStream = try {
                sink.openOutput(meta).also { outputOpened = true }
            } catch (e: Exception) {
                writeFailed = e.message ?: "无法保存文件"
                null
            }

            try {
                try {
                    if (meta.size >= 0) {
                        val target = outStream ?: NullOutputStream
                        TransferProtocol.copyExact(
                            input = input,
                            output = target,
                            size = meta.size,
                            digest = digest,
                            cancelled = cancelled,
                            onBytes = { copied ->
                                fileCopied = copied
                                val overall = transferredTotal + copied
                                listener.onProgress(
                                    TransferProgress(
                                        fileIndex = meta.index,
                                        fileCount = helloOk.fileCount,
                                        fileName = meta.name,
                                        fileBytes = copied,
                                        fileSize = meta.size,
                                        totalBytes = overall,
                                        totalSize = helloOk.totalBytes,
                                        bytesPerSecond = speed.update(overall),
                                    ),
                                )
                            },
                        )
                    } else {
                        while (true) {
                            val chunk = TransferProtocol.readFrame(input)
                            if (chunk.type == TransferProtocol.TYPE_CANCEL) throw TransferCancelledException()
                            if (chunk.type != TransferProtocol.TYPE_CHUNK) throw TransferProtocolException("expected chunk")
                            if (chunk.payload.isEmpty()) break
                            outStream?.write(chunk.payload)
                            digest.update(chunk.payload)
                            fileCopied += chunk.payload.size
                            val overall = transferredTotal + fileCopied
                            listener.onProgress(
                                TransferProgress(
                                    fileIndex = meta.index,
                                    fileCount = helloOk.fileCount,
                                    fileName = meta.name,
                                    fileBytes = fileCopied,
                                    fileSize = fileCopied,
                                    totalBytes = overall,
                                    totalSize = helloOk.totalBytes.coerceAtLeast(overall),
                                    bytesPerSecond = speed.update(overall),
                                ),
                            )
                        }
                        outStream?.flush()
                    }
                } catch (e: Exception) {
                    // Abandon partially written MediaStore / file entries on cancel or I/O errors.
                    if (outputOpened) {
                        sink.onFileFailed(meta, e.message ?: "传输中断")
                        outputOpened = false
                    }
                    throw e
                } finally {
                    try {
                        outStream?.close()
                    } catch (_: Exception) {
                    }
                }

                val hashFrame = TransferProtocol.readFrame(input)
                if (hashFrame.type == TransferProtocol.TYPE_CANCEL) {
                    if (outputOpened) {
                        sink.onFileFailed(meta, "已取消")
                        outputOpened = false
                    }
                    throw TransferCancelledException()
                }
                if (hashFrame.type != TransferProtocol.TYPE_FILE_HASH) throw TransferProtocolException("expected hash")
                val fileHash = TransferProtocol.decodeFileHash(hashFrame.payload)
                val actual = digest.digest()
                val ok = writeFailed == null && fileHash.index == meta.index && Checksums.matches(fileHash.sha256, actual)
                TransferProtocol.writeFrame(
                    output,
                    TransferProtocol.TYPE_FILE_ACK,
                    TransferProtocol.encodeFileAck(TransferProtocol.FileAck(meta.index, ok)),
                )
                if (!ok) {
                    val reason = writeFailed ?: "校验失败：${meta.name}"
                    if (outputOpened) {
                        sink.onFileFailed(meta, reason)
                        outputOpened = false
                    }
                    throw TransferProtocolException(reason)
                }
                sink.onFileSaved(meta, actual, fileCopied)
                outputOpened = false
                transferredTotal += fileCopied
            } catch (e: Exception) {
                if (outputOpened) {
                    try {
                        sink.onFileFailed(meta, e.message ?: "传输中断")
                    } catch (_: Exception) {
                    }
                }
                throw e
            }
        }

        val done = TransferProtocol.readFrame(input)
        if (done.type == TransferProtocol.TYPE_CANCEL) throw TransferCancelledException()
        if (done.type != TransferProtocol.TYPE_ALL_DONE) throw TransferProtocolException("expected done")
    }

    private object NullOutputStream : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}

class SpeedMeter(
    private val windowMs: Long = 800L,
) {
    private var lastTime = System.nanoTime()
    private var lastBytes = 0L
    private var lastSpeed = 0.0

    fun update(totalBytes: Long): Double {
        val now = System.nanoTime()
        val elapsedMs = (now - lastTime) / 1_000_000.0
        if (elapsedMs >= windowMs) {
            val delta = (totalBytes - lastBytes).coerceAtLeast(0L)
            lastSpeed = if (elapsedMs > 0) delta * 1000.0 / elapsedMs else 0.0
            lastTime = now
            lastBytes = totalBytes
        }
        return lastSpeed
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.2f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

fun formatSpeed(bytesPerSecond: Double): String {
    val mb = bytesPerSecond / (1024.0 * 1024.0)
    return String.format("%.2f MB/s", mb)
}
