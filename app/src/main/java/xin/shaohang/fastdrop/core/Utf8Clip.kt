package xin.shaohang.fastdrop.core

/**
 * Clip UTF-8 text to a byte budget without splitting a code point.
 */
object Utf8Clip {
    data class Result(
        val text: String,
        val bytes: ByteArray,
        val truncated: Boolean,
    )

    fun clip(text: String, maxBytes: Int): Result {
        require(maxBytes >= 0)
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return Result("", ByteArray(0), truncated = false)
        }
        val full = trimmed.toByteArray(Charsets.UTF_8)
        if (full.size <= maxBytes) {
            return Result(trimmed, full, truncated = false)
        }
        val builder = StringBuilder()
        var used = 0
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            val charCount = Character.charCount(cp)
            val piece = String(Character.toChars(cp))
            val pieceBytes = piece.toByteArray(Charsets.UTF_8)
            if (used + pieceBytes.size > maxBytes) break
            builder.append(piece)
            used += pieceBytes.size
            i += charCount
        }
        val clipped = builder.toString()
        return Result(clipped, clipped.toByteArray(Charsets.UTF_8), truncated = true)
    }

    /** True if [bytes] decode as well-formed UTF-8 (no replacement needed for truncated tails). */
    fun isWellFormed(bytes: ByteArray): Boolean {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
            decoder.decode(java.nio.ByteBuffer.wrap(bytes))
            true
        } catch (_: Exception) {
            false
        }
    }
}
