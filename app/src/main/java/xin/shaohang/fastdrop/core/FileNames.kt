package xin.shaohang.fastdrop.core

/**
 * Pure helpers for safe on-disk / MediaStore display names.
 * Kept free of Android APIs so unit tests can cover collision handling.
 */
object FileNames {
    fun sanitize(raw: String): String = TransferProtocol.sanitizeFileName(raw)

    /**
     * Returns [preferred] if unused, otherwise `base (1).ext`, `base (2).ext`, …
     */
    fun uniqueAmong(preferred: String, existing: Set<String>): String {
        val safe = sanitize(preferred)
        if (safe !in existing) return safe
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        var index = 1
        while (index < 10_000) {
            val candidate = "$base ($index)$ext"
            if (candidate !in existing) return candidate
            index++
        }
        return "$base-${System.currentTimeMillis()}$ext"
    }
}
