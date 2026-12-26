package xin.shaohang.fastdrop.net

/**
 * Chunked GATT blob protocol used when ATT MTU cannot carry a full session payload.
 *
 * Blob layout (big-endian):
 *   magic 'B''S' | uint16 payloadUtf8Len | payload utf8 | uint8 nameLen | name utf8
 */
object GattChunk {
    const val DEFAULT_CHUNK = 160
    private const val MAGIC_0 = 'B'.code.toByte()
    private const val MAGIC_1 = 'S'.code.toByte()

    fun encodeBlob(payload: String, displayName: String): ByteArray {
        val payloadBytes = payload.toByteArray(Charsets.UTF_8)
        val nameBytes = displayName.toByteArray(Charsets.UTF_8)
        require(payloadBytes.size <= 0xFFFF) { "payload too large" }
        require(nameBytes.size <= 255) { "name too large" }
        val out = ByteArray(2 + 2 + payloadBytes.size + 1 + nameBytes.size)
        var i = 0
        out[i++] = MAGIC_0
        out[i++] = MAGIC_1
        out[i++] = ((payloadBytes.size ushr 8) and 0xFF).toByte()
        out[i++] = (payloadBytes.size and 0xFF).toByte()
        System.arraycopy(payloadBytes, 0, out, i, payloadBytes.size)
        i += payloadBytes.size
        out[i++] = nameBytes.size.toByte()
        System.arraycopy(nameBytes, 0, out, i, nameBytes.size)
        return out
    }

    data class Blob(
        val payload: String,
        val displayName: String,
    )

    fun decodeBlob(bytes: ByteArray): Blob {
        require(bytes.size >= 5) { "blob too short" }
        require(bytes[0] == MAGIC_0 && bytes[1] == MAGIC_1) { "bad blob magic" }
        val payloadLen = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        var i = 4
        require(i + payloadLen + 1 <= bytes.size) { "payload truncated" }
        val payload = String(bytes, i, payloadLen, Charsets.UTF_8)
        i += payloadLen
        val nameLen = bytes[i].toInt() and 0xFF
        i += 1
        require(i + nameLen <= bytes.size) { "name truncated" }
        val name = if (nameLen == 0) "" else String(bytes, i, nameLen, Charsets.UTF_8)
        return Blob(payload, name)
    }

    fun lengthPrefix(total: Int): ByteArray {
        require(total in 0..0xFFFF)
        return byteArrayOf(((total ushr 8) and 0xFF).toByte(), (total and 0xFF).toByte())
    }

    fun parseLengthPrefix(bytes: ByteArray): Int {
        require(bytes.size >= 2) { "length prefix missing" }
        return ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
    }

    fun offsetBytes(offset: Int): ByteArray {
        require(offset in 0..0xFFFF)
        return byteArrayOf(((offset ushr 8) and 0xFF).toByte(), (offset and 0xFF).toByte())
    }

    fun parseOffset(bytes: ByteArray): Int {
        require(bytes.size >= 2) { "offset missing" }
        return ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
    }

    fun slice(data: ByteArray, offset: Int, maxLen: Int = DEFAULT_CHUNK): ByteArray {
        if (offset < 0 || offset >= data.size || maxLen <= 0) return ByteArray(0)
        val end = minOf(data.size, offset + maxLen)
        return data.copyOfRange(offset, end)
    }

    fun assemble(chunks: List<ByteArray>, expectedLength: Int): ByteArray {
        val out = ByteArrayOutput()
        chunks.forEach { out.write(it) }
        val assembled = out.toByteArray()
        require(assembled.size == expectedLength) {
            "assembled ${assembled.size} != expected $expectedLength"
        }
        return assembled
    }

    private class ByteArrayOutput {
        private val buf = ArrayList<Byte>()
        fun write(bytes: ByteArray) {
            bytes.forEach { buf.add(it) }
        }
        fun toByteArray(): ByteArray = ByteArray(buf.size) { buf[it] }
    }
}
