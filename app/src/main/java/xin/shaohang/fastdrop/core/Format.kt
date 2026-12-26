package xin.shaohang.fastdrop.core

import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    var value = bytes / 1024.0
    var unit = 0
    val units = listOf("KB", "MB", "GB", "TB")
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return String.format(Locale.ROOT, "%.1f %s", value, units[unit])
}

/** Names what a broken-off receive never got: [current] was on its way, [remaining] counts it. */
fun unreceivedLabel(current: String?, remaining: Int): String = when {
    current == null -> "$remaining 个文件"
    remaining > 1 -> "$current 等 $remaining 个文件"
    else -> current
}
