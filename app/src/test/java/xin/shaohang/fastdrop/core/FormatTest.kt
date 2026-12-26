package xin.shaohang.fastdrop.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun unreceivedFilesAreDescribedByWhatIsKnown() {
        assertEquals("a.jpg", unreceivedLabel("a.jpg", 1))
        assertEquals("a.jpg 等 3 个文件", unreceivedLabel("a.jpg", 3))
        assertEquals("2 个文件", unreceivedLabel(null, 2))
    }
}
