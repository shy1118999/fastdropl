package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SharedTextTest {
    @Test
    fun blankTextSendsNothing() {
        assertNull(SharedText.compose("标题", "  \n "))
        assertNull(SharedText.compose("标题", null))
    }

    @Test
    fun aPageTitleIsKeptAboveItsAddress() {
        assertEquals("标题\nhttps://example.com/a", SharedText.compose("标题", "https://example.com/a"))
        assertEquals("看看 标题", SharedText.compose("标题", "看看 标题"))
        assertEquals("你好", SharedText.compose(null, " 你好 "))
    }

    @Test
    fun linksAreNamedAsLinks() {
        assertEquals("分享的链接.txt", SharedText.fileName("标题\nhttps://example.com/a?b=1"))
        assertEquals("分享的文字.txt", SharedText.fileName("打开 https://example.com 看看"))
    }

    @Test
    fun aReceivedMessageIsKeptInMemory() {
        var received: String? = null
        val incoming = SharedText.incoming { received = it }
        val bytes = "你好，世界".toByteArray()
        // Chunks may split a character.
        incoming.stream.write(bytes, 0, 4)
        incoming.stream.write(bytes, 4, bytes.size - 4)
        incoming.commit(bytes.size.toLong())
        assertEquals("你好，世界", received)
    }

    @Test
    fun anOversizedMessageIsRefused() {
        val incoming = SharedText.incoming {}
        incoming.stream.write(ByteArray(SharedText.MAX_BYTES))
        assertThrows(IOException::class.java) { incoming.stream.write(0) }
    }

    @Test
    fun theLimitCountsBytesNotCharacters() {
        assertTrue(SharedText.fits("a".repeat(SharedText.MAX_BYTES)))
        assertFalse(SharedText.fits("字".repeat(SharedText.MAX_BYTES / 2)))
    }
}
