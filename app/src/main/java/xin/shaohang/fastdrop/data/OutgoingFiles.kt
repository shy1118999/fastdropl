package xin.shaohang.fastdrop.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import xin.shaohang.fastdrop.core.FileNames
import xin.shaohang.fastdrop.core.OutgoingFile

data class PickedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mime: String,
)

object OutgoingFiles {
    fun resolve(resolver: ContentResolver, uris: List<Uri>): List<PickedFile> {
        return uris.map { uri ->
            var name = "file"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                    }
                }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            PickedFile(
                uri = uri,
                name = FileNames.sanitize(name),
                size = size,
                mime = mime,
            )
        }
    }

    fun toOutgoing(resolver: ContentResolver, files: List<PickedFile>): List<OutgoingFile> {
        return files.map { file ->
            OutgoingFile(
                name = file.name,
                mime = file.mime,
                size = file.size,
                openStream = {
                    resolver.openInputStream(file.uri)
                        ?: throw IllegalStateException("无法读取 ${file.name}")
                },
            )
        }
    }
}
