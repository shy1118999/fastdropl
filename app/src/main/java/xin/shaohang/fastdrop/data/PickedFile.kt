package xin.shaohang.fastdrop.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import xin.shaohang.fastdrop.core.FileNames
import xin.shaohang.fastdrop.core.OutgoingFile
import xin.shaohang.fastdrop.core.UnreadableFileException

data class PickedFile(val uri: Uri, val name: String, val size: Long, val mime: String) {
    fun toOutgoing(resolver: ContentResolver) = OutgoingFile(name, mime, size) {
        runCatching { resolver.openInputStream(uri) }.getOrNull() ?: throw UnreadableFileException(name)
    }

    companion object {
        /** Queries and opens each item, so call off the main thread. Unreadable ones are skipped. */
        fun resolve(resolver: ContentResolver, uris: List<Uri>): List<PickedFile> = uris.mapNotNull { uri ->
            runCatching {
                // A query can succeed, or return nothing, for a file we may not open.
                checkNotNull(resolver.openInputStream(uri)).close()
                var name: String? = null
                var size = -1L
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            name = cursor.getString(0)
                            if (!cursor.isNull(1)) size = cursor.getLong(1)
                        }
                    }
                PickedFile(
                    uri = uri,
                    name = FileNames.sanitize(name ?: uri.lastPathSegment ?: "file"),
                    size = size,
                    mime = resolver.getType(uri) ?: "application/octet-stream",
                )
            }.getOrNull()
        }
    }
}
