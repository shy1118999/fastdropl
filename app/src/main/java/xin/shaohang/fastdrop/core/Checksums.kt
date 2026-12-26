package xin.shaohang.fastdrop.core

import java.io.InputStream
import java.security.MessageDigest

object Checksums {
    const val SHA256_BYTES = 32
    const val BUFFER_SIZE = 256 * 1024

    fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

    fun sha256(data: ByteArray): ByteArray = sha256().digest(data)

    fun sha256(stream: InputStream): ByteArray {
        val digest = sha256()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest()
    }

    fun sha256Hex(data: ByteArray): String = Bytes.toHex(sha256(data))

    fun matches(expected: ByteArray, actual: ByteArray): Boolean {
        if (expected.size != SHA256_BYTES || actual.size != SHA256_BYTES) return false
        return Bytes.constantTimeEquals(expected, actual)
    }
}
