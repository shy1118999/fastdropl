package xin.shaohang.fastdrop.data

import android.content.Context
import kotlin.random.Random

/**
 * LocalSend-style stable display name: random Chinese alias on first launch,
 * editable afterwards.
 */
class DisplayNameStore(
    context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getOrCreate(): String {
        val existing = prefs.getString(KEY_NAME, null)?.trim().orEmpty()
        if (existing.isNotEmpty()) return existing
        val generated = generate()
        prefs.edit().putString(KEY_NAME, generated).apply()
        return generated
    }

    fun current(): String = getOrCreate()

    fun save(raw: String): String {
        val cleaned = raw.trim().replace('\n', ' ').replace('\r', ' ').take(MAX_LEN)
        val value = cleaned.ifBlank { generate() }
        prefs.edit().putString(KEY_NAME, value).apply()
        return value
    }

    companion object {
        private const val PREFS = "fastdrop_identity"
        private const val KEY_NAME = "display_name"
        const val MAX_LEN = 24

        private val ADJECTIVES = listOf(
            "欢快的", "静谧的", "明亮的", "敏捷的", "温柔的", "勇敢的", "机灵的", "清澈的",
            "温暖的", "飞驰的", "悠然的", "闪亮的", "冷静的", "热情的", "轻盈的", "坚定的",
        )
        private val NOUNS = listOf(
            "狐狸", "松树", "海豚", "云朵", "枫叶", "星辰", "山雀", "清泉",
            "橘猫", "竹叶", "旅人", "灯塔", "海风", "银杏", "飞鱼", "晨露",
        )

        fun generate(random: Random = Random.Default): String {
            val adj = ADJECTIVES[random.nextInt(ADJECTIVES.size)]
            val noun = NOUNS[random.nextInt(NOUNS.size)]
            val suffix = random.nextInt(10, 100)
            return "$adj$noun-$suffix"
        }
    }
}
