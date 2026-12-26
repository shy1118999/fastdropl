package xin.shaohang.fastdrop.data

import android.content.Context

/** The name the other phone sees. Generated once, editable afterwards. */
class DisplayName(context: Context) {
    private val prefs = context.getSharedPreferences("fastdrop_identity", Context.MODE_PRIVATE)

    fun current(): String = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: save(generate())

    fun save(raw: String): String {
        val name = raw.replace(Regex("\\s+"), " ").trim().take(MAX_LENGTH).ifEmpty { generate() }
        prefs.edit().putString(KEY, name).apply()
        return name
    }

    private fun generate() = ADJECTIVES.random() + NOUNS.random()

    companion object {
        /** Keeps generated names within one BLE advertisement. */
        private val ADJECTIVES = listOf("欢快", "静谧", "明亮", "敏捷", "温柔", "勇敢", "机灵", "清澈", "悠然", "轻盈")
        private val NOUNS = listOf("狐狸", "松树", "海豚", "云朵", "枫叶", "星辰", "山雀", "橘猫", "灯塔", "飞鱼")
        private const val KEY = "display_name"
        const val MAX_LENGTH = 20
    }
}
