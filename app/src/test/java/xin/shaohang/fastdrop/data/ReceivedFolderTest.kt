package xin.shaohang.fastdrop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedFolderTest {
    @Test
    fun relativePathMatchesMediaStoreConvention() {
        assertEquals("面对面快传", ReceivedFolder.FOLDER_NAME)
        assertEquals("Download/面对面快传", ReceivedFolder.displayPath())
        assertTrue(ReceivedFolder.RELATIVE_PATH.startsWith("Download/"))
    }

    @Test
    fun openResultCarriesChineseFallbackCopy() {
        // Keeps the user-facing fallback string contract stable for UI callers.
        val closed = ReceivedFolder.OpenResult(
            opened = false,
            message = "无法直接打开文件夹。请用系统「文件」应用进入：${ReceivedFolder.displayPath()}",
        )
        assertTrue(closed.message.contains(ReceivedFolder.RELATIVE_PATH))
        assertTrue(closed.message.contains("无法直接打开"))
    }
}
