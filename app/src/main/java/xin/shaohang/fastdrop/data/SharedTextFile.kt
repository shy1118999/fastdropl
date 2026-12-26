package xin.shaohang.fastdrop.data

import android.content.Context
import androidx.core.content.FileProvider
import xin.shaohang.fastdrop.core.SharedText
import java.io.File

/** Kept while history may still open them; clearing history removes them. */
fun sharedTextFolder(context: Context) = File(context.cacheDir, "shared")

/** Writes to disk, so call off the main thread. */
fun saveSharedText(context: Context, content: String): PickedFile {
    val folder = File(sharedTextFolder(context), System.currentTimeMillis().toString()).apply { mkdirs() }
    val file = File(folder, SharedText.fileName(content)).apply { writeText(content) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    return PickedFile(uri, file.name, file.length(), "text/plain")
}
