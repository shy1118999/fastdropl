package xin.shaohang.fastdrop.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import xin.shaohang.fastdrop.core.FileNames
import xin.shaohang.fastdrop.core.FileSink
import xin.shaohang.fastdrop.core.IncomingFile
import xin.shaohang.fastdrop.core.SharedText
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A verified item: a saved file with its [uri], or a [text] message that was never written out. */
data class ReceivedFile(val name: String, val size: Long, val mime: String, val uri: Uri?, val text: String? = null)

const val RECEIVE_FOLDER = "递一下"

/** Writes incoming files to `Download/递一下/`; [saved] lists everything that passed verification. */
class DownloadSink(private val context: Context) : FileSink {
    val saved = mutableListOf<ReceivedFile>()

    override fun create(name: String, mime: String): IncomingFile {
        if (mime == SharedText.MIME) {
            return SharedText.incoming { saved += ReceivedFile(name, it.toByteArray().size.toLong(), mime, null, it) }
        }
        // MediaStore renames files whose extension disagrees with the MIME type,
        // so the extension wins over whatever the sender reported.
        val extension = name.substringAfterLast('.', "").lowercase()
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mediaStoreFile(name, type)
        } else {
            legacyFile(name, type)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mediaStoreFile(name: String, mime: String): IncomingFile {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$RECEIVE_FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法写入下载目录")
        val output = resolver.openOutputStream(uri) ?: run {
            resolver.delete(uri, null, null)
            throw IOException("无法写入下载目录")
        }
        return object : IncomingFile {
            override val stream: OutputStream = output

            override fun commit(bytes: Long) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                // The provider may have added " (1)" to avoid a collision.
                val actual = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                saved += ReceivedFile(actual ?: name, bytes, mime, uri)
            }

            override fun discard() {
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyFile(name: String, mime: String): IncomingFile {
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            RECEIVE_FOLDER,
        )
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("无法创建下载目录，请检查存储权限")
        val file = File(folder, FileNames.unique(name) { File(folder, it).exists() })
        val output = file.outputStream()
        return object : IncomingFile {
            override val stream: OutputStream = output

            override fun commit(bytes: Long) {
                MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(mime), null)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                saved += ReceivedFile(file.name, bytes, mime, uri)
            }

            override fun discard() {
                file.delete()
            }
        }
    }
}
