package xin.shaohang.fastdrop.core

/**
 * Scan-response contents: 4-byte session id followed by the sender's name.
 * Legacy advertising allows 31 bytes per packet; overflowing it makes the whole
 * advertisement fail, so the name is clipped here.
 */
object BleBeacon {
    const val LEGACY_LIMIT = 31

    /** AD length + AD type + 2-byte company id. */
    const val MANUFACTURER_OVERHEAD = 4

    /** Company id reserved by the Bluetooth SIG for testing / unassigned use. */
    const val COMPANY_ID = 0xFFFF

    private const val ID_BYTES = 4
    const val MAX_NAME_BYTES = LEGACY_LIMIT - MANUFACTURER_OVERHEAD - ID_BYTES

    data class Beacon(val sessionId: Int, val name: String)

    fun encode(sessionId: Int, name: String): ByteArray {
        val id = ByteArray(ID_BYTES) { (sessionId ushr (24 - it * 8)).toByte() }
        return id + clipUtf8(name, MAX_NAME_BYTES).toByteArray()
    }

    fun decode(data: ByteArray): Beacon? {
        if (data.size < ID_BYTES) return null
        var id = 0
        repeat(ID_BYTES) { id = (id shl 8) or (data[it].toInt() and 0xFF) }
        return Beacon(id, String(data, ID_BYTES, data.size - ID_BYTES))
    }

    /** Longest prefix of [text] that fits in [maxBytes] without splitting a code point. */
    fun clipUtf8(text: String, maxBytes: Int): String {
        var used = 0
        var end = 0
        while (end < text.length) {
            val chars = Character.charCount(text.codePointAt(end))
            used += text.substring(end, end + chars).toByteArray().size
            if (used > maxBytes) break
            end += chars
        }
        return text.substring(0, end)
    }
}
