package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Utf8ClipTest {
    @Test
    fun generatedAliasFitsAdvertiseBudget() {
        val name = "欢快的狐狸-42"
        assertEquals(18, name.toByteArray(Charsets.UTF_8).size)
        val clipped = Utf8Clip.clip(name, 20)
        assertFalse(clipped.truncated)
        assertEquals(name, clipped.text)
        assertTrue(Utf8Clip.isWellFormed(clipped.bytes))
    }

    @Test
    fun chineseNameClipsOnCharacterBoundary() {
        val name = "欢快的狐狸猫狗鱼" // 8 chars * 3 = 24 bytes
        val clipped = Utf8Clip.clip(name, 20)
        assertTrue(clipped.truncated)
        assertTrue(clipped.bytes.size <= 20)
        assertTrue(Utf8Clip.isWellFormed(clipped.bytes))
        assertEquals(clipped.text, String(clipped.bytes, Charsets.UTF_8))
        assertEquals("欢快的狐狸猫", clipped.text)
        assertFalse(clipped.text.contains('\uFFFD'))
    }

    @Test
    fun shortAsciiUnchanged() {
        val clipped = Utf8Clip.clip("PhoneA", 20)
        assertFalse(clipped.truncated)
        assertEquals("PhoneA", clipped.text)
    }

    @Test
    fun naiveByteTakeCanSplitChinese() {
        val raw = "欢快的狐狸猫狗鱼".toByteArray(Charsets.UTF_8)
        val naive = raw.copyOf(20)
        assertTrue(raw.size > 20)
        assertFalse(Utf8Clip.isWellFormed(naive))
    }
}
