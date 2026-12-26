package xin.shaohang.fastdrop.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class HistoryStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "transfer_history.json")
    private val lock = Any()

    fun list(): List<HistoryRecord> = synchronized(lock) {
        readAll().sortedByDescending { it.timestampMs }
    }

    fun add(record: HistoryRecord) = synchronized(lock) {
        val all = readAll().toMutableList()
        all.add(0, record)
        writeAll(all.take(500))
    }

    fun addAll(records: List<HistoryRecord>) = synchronized(lock) {
        if (records.isEmpty()) return
        val all = readAll().toMutableList()
        all.addAll(0, records)
        writeAll(all.take(500))
    }

    fun newId(): String = UUID.randomUUID().toString()

    private fun readAll(): List<HistoryRecord> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        HistoryRecord(
                            id = obj.optString("id"),
                            fileName = obj.optString("fileName"),
                            sizeBytes = obj.optLong("sizeBytes"),
                            timestampMs = obj.optLong("timestampMs"),
                            direction = HistoryDirection.valueOf(obj.optString("direction", "SENT")),
                            status = HistoryStatus.valueOf(obj.optString("status", "SUCCESS")),
                            savedUri = obj.optString("savedUri").ifBlank { null },
                            mimeType = obj.optString("mimeType").ifBlank { null },
                            peerName = obj.optString("peerName").ifBlank { null },
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAll(records: List<HistoryRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("fileName", record.fileName)
                    put("sizeBytes", record.sizeBytes)
                    put("timestampMs", record.timestampMs)
                    put("direction", record.direction.name)
                    put("status", record.status.name)
                    put("savedUri", record.savedUri ?: "")
                    put("mimeType", record.mimeType ?: "")
                    put("peerName", record.peerName ?: "")
                },
            )
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(array.toString())
            tmp.delete()
        }
    }
}
