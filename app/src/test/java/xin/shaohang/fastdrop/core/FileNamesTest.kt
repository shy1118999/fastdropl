package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    @Test
    fun uniqueAmongKeepsPreferredWhenFree() {
        assertEquals("photo.jpg", FileNames.uniqueAmong("photo.jpg", emptySet()))
        assertEquals("photo.jpg", FileNames.uniqueAmong("photo.jpg", setOf("other.png")))
    }

    @Test
    fun uniqueAmongAddsNumericSuffix() {
        val existing = setOf("photo.jpg", "photo (1).jpg")
        assertEquals("photo (2).jpg", FileNames.uniqueAmong("photo.jpg", existing))
    }

    @Test
    fun uniqueAmongHandlesNamesWithoutExtension() {
        val existing = setOf("notes", "notes (1)")
        assertEquals("notes (2)", FileNames.uniqueAmong("notes", existing))
    }

    @Test
    fun sanitizeStripsTraversalAndControlChars() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("name.txt", FileNames.sanitize("safe/name.txt"))
        assertEquals("name.txt", FileNames.sanitize("safe\\name.txt"))
        assertEquals("a_b.txt", FileNames.sanitize("a\u0000b.txt"))
        assertEquals("file", FileNames.sanitize(".."))
        assertEquals("file", FileNames.sanitize("..."))
        assertEquals("file", FileNames.sanitize(":::"))
        assertTrue(FileNames.sanitize("正常文件.apk").contains("正常"))
        assertFalse(FileNames.sanitize("evil:name|x").contains(":"))
        assertFalse(FileNames.sanitize("evil:name|x").contains("|"))
    }

    @Test
    fun sanitizeCapsLength() {
        val longName = "a".repeat(400) + ".bin"
        assertEquals(180, FileNames.sanitize(longName).length)
    }
}
