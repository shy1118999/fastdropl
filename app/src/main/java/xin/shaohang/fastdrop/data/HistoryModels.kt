package xin.shaohang.fastdrop.data

enum class HistoryDirection { SENT, RECEIVED }

enum class HistoryStatus { SUCCESS, FAILED, CANCELLED }

data class HistoryRecord(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val timestampMs: Long,
    val direction: HistoryDirection,
    val status: HistoryStatus,
    val savedUri: String?,
    val mimeType: String?,
    /** Peer display name when known (LocalSend-style alias). */
    val peerName: String? = null,
)
