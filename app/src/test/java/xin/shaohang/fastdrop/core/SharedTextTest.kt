package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
}
