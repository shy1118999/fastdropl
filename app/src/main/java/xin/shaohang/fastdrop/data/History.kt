package xin.shaohang.fastdrop.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class Direction { SENT, RECEIVED }

enum class Outcome { SUCCESS, FAILED, CANCELLED }

data class HistoryRecord(
    val fileName: String,
    val sizeBytes: Long,
    val direction: Direction,
    val status: Outcome,
    val uri: String?,
    val mimeType: String?,
    val peerName: String?,
    /** The whole message, for text transfers. */
    val text: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
)

/** JSON file, newest first. Field names match 1.x so existing history survives the upgrade. */
class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "transfer_history.json")
    private val state = MutableStateFlow(load())
    val records: StateFlow<List<HistoryRecord>> = state

    @Synchronized
    fun add(records: List<HistoryRecord>) {
        if (records.isEmpty()) return
        state.value = (records + state.value).take(500)
        save(state.value)
    }

    /** Forgets one record; the file itself stays. */
    @Synchronized
    fun remove(id: String) {
        state.value = state.value.filterNot { it.id == id }
        save(state.value)
    }

    /** Received files stay; text messages exist only here, so they go. */
    @Synchronized
    fun clear() {
        state.value = emptyList()
        save(state.value)
    }

    private fun load(): List<HistoryRecord> = runCatching {
        val array = JSONArray(file.readText())
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            HistoryRecord(
                id = item.optString("id"),
                fileName = item.optString("fileName"),
                sizeBytes = item.optLong("sizeBytes"),
                timestampMs = item.optLong("timestampMs"),
                direction = Direction.valueOf(item.getString("direction")),
                status = Outcome.valueOf(item.getString("status")),
                uri = item.optString("savedUri").ifEmpty { null },
                mimeType = item.optString("mimeType").ifEmpty { null },
                peerName = item.optString("peerName").ifEmpty { null },
                text = item.optString("text").ifEmpty { null },
            )
        }
    }.getOrDefault(emptyList())

    private fun save(records: List<HistoryRecord>) {
        val array = JSONArray()
        records.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("fileName", it.fileName)
                    .put("sizeBytes", it.sizeBytes)
                    .put("timestampMs", it.timestampMs)
                    .put("direction", it.direction.name)
                    .put("status", it.status.name)
                    .put("savedUri", it.uri.orEmpty())
                    .put("mimeType", it.mimeType.orEmpty())
                    .put("peerName", it.peerName.orEmpty())
                    .put("text", it.text.orEmpty()),
            )
        }
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(array.toString())
            temp.renameTo(file)
        }
    }
}
