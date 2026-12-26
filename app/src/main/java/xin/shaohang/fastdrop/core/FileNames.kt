package xin.shaohang.fastdrop.core

object FileNames {
    private const val FORBIDDEN = "/\\:*?\"<>|"
    private const val MAX_BYTES = 200

    /** Makes a peer-supplied name safe to use as a single path segment. */
    fun sanitize(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.map { if (it.isISOControl() || it in FORBIDDEN) '_' else it }
            .joinToString("")
            .trim()
            .trim('.')
            .trim()
        if (cleaned.all { it == '_' || it == '.' }) return "file"
        if (cleaned.toByteArray().size <= MAX_BYTES) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val ext = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
        return BleBeacon.clipUtf8(cleaned.removeSuffix(ext), MAX_BYTES - ext.toByteArray().size) + ext
    }

    /** `name.ext`, then `name (1).ext`, `name (2).ext`, … */
    fun unique(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return generateSequence(1) { it + 1 }.map { "$base ($it)$ext" }.first { !taken(it) }
    }
}
