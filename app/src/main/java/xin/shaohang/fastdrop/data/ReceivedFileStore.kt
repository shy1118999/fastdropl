package xin.shaohang.fastdrop.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import xin.shaohang.fastdrop.core.FileNames
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

class ReceivedFileStore(
    private val context: Context,
) {
    data class Saved(
        val uri: Uri,
        val displayPath: String,
    )

    private data class Pending(
        val uri: Uri,
        val file: File?,
        val displayPath: String,
    )

    private val pending = mutableMapOf<Uri, Pending>()
    private val pendingLock = Any()

    fun openOutput(fileName: String, mime: String): Pair<Uri, OutputStream> {
        val safe = FileNames.sanitize(fileName)
        val resolvedMime = mime.ifBlank { guessMime(safe) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            openMediaStore(safe, resolvedMime)
        } else {
            openLegacy(safe)
        }
    }

    fun finish(uri: Uri, success: Boolean) {
        val item = synchronized(pendingLock) { pending.remove(uri) } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (success) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                try {
                    context.contentResolver.update(uri, values, null, null)
                } catch (_: Exception) {
                }
            } else {
                try {
                    context.contentResolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
            }
        } else {
            if (!success) {
                item.file?.delete()
            }
        }
    }

    /** Drop any in-flight MediaStore / file entries after cancel or hard failure. */
    fun abandonAll() {
        val items = synchronized(pendingLock) {
            val copy = pending.values.toList()
            pending.clear()
            copy
        }
        for (item in items) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    context.contentResolver.delete(item.uri, null, null)
                } catch (_: Exception) {
                }
            } else {
                item.file?.delete()
            }
        }
    }

    fun displayPath(uri: Uri): String {
        return synchronized(pendingLock) { pending[uri]?.displayPath } ?: uri.toString()
    }

    private fun openMediaStore(fileName: String, mime: String): Pair<Uri, OutputStream> {
        val unique = uniqueDisplayName(fileName)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, unique)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/面对面快传")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("无法写入下载目录")
        val stream = try {
            resolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("无法打开输出流")
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
        synchronized(pendingLock) {
            pending[uri] = Pending(uri, null, "Download/面对面快传/$unique")
        }
        return uri to stream
    }

    @Suppress("DEPRECATION")
    private fun openLegacy(fileName: String): Pair<Uri, OutputStream> {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "面对面快传",
        )
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("无法创建下载目录")
        }
        val unique = uniqueFile(dir, fileName)
        val stream = FileOutputStream(unique)
        val uri = Uri.fromFile(unique)
        synchronized(pendingLock) {
            pending[uri] = Pending(uri, unique, unique.absolutePath)
        }
        return uri to stream
    }

    private fun uniqueDisplayName(fileName: String): String {
        val existing = mutableSetOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("%面对面快传%"),
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idx >= 0) {
                        val name = cursor.getString(idx) ?: continue
                        existing += name
                    }
                }
            }
        }
        synchronized(pendingLock) {
            pending.values.forEach { existing += File(it.displayPath).name }
        }
        return FileNames.uniqueAmong(fileName, existing)
    }

    private fun uniqueFile(dir: File, fileName: String): File {
        val existing = dir.list()?.toMutableSet() ?: mutableSetOf()
        val uniqueName = FileNames.uniqueAmong(fileName, existing)
        return File(dir, uniqueName)
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
