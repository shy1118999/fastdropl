package xin.shaohang.fastdrop.ui

import android.net.Uri

/** What another app's share sheet, or a launcher shortcut, asked for. */
sealed interface Request {
    data class Files(val uris: List<Uri>) : Request
    data class Text(val content: String) : Request
    data object PickFiles : Request
    data object Receive : Request
}
