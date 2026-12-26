package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    @Test
    fun stripsPathsAndForbiddenCharacters() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("b.txt", FileNames.sanitize("a\\b.txt"))
        assertEquals("a_b_.txt", FileNames.sanitize("a:b?.txt"))
        assertEquals("file", FileNames.sanitize(".."))
        assertEquals("file", FileNames.sanitize("   "))
    }

    @Test
    fun longNamesKeepTheirExtension() {
        val name = FileNames.sanitize("照".repeat(200) + ".jpg")
        assertTrue(name.endsWith(".jpg"))
        assertTrue(name.toByteArray().size <= 200)
    }

    @Test
    fun numbersCollisions() {
        val taken = setOf("a.txt", "a (1).txt")
        assertEquals("a (2).txt", FileNames.unique("a.txt") { it in taken })
        assertEquals("b", FileNames.unique("b") { it in taken })
    }
}
