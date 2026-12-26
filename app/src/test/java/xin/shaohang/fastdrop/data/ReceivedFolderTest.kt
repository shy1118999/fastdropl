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
}
