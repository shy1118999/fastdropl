package xin.shaohang.fastdrop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DisplayNameStoreTest {
    @Test
    fun generate_usesChineseAdjectiveAndNoun() {
        val name = DisplayNameStore.generate(Random(42))
        assertTrue(name.contains('-'))
        val suffix = name.substringAfterLast('-').toIntOrNull()
        assertTrue(suffix != null && suffix in 10..99)
        assertTrue(name.any { it.code > 127 })
    }

    @Test
    fun generate_isDeterministicWithSameSeed() {
        assertEquals(
            DisplayNameStore.generate(Random(7)),
            DisplayNameStore.generate(Random(7)),
        )
    }

    @Test
    fun maxLen_isReasonableForAdvertise() {
        assertTrue(DisplayNameStore.MAX_LEN in 12..32)
    }
}
