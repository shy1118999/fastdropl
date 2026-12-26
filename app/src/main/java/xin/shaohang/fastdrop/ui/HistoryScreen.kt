package xin.shaohang.fastdrop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.core.formatBytes
import xin.shaohang.fastdrop.data.Direction
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.Outcome
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(history: HistoryStore, onBack: () -> Unit) {
    val records by history.records.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    BackHandler(onBack = onBack)

    Page(title = "传输记录", onBack = onBack) {
        TextButton(onClick = { context.openReceiveFolder() }) { Text("打开接收目录") }
        if (records.isEmpty()) {
            Text("还没有传输记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(records, key = { it.id }) { record ->
                val direction = if (record.direction == Direction.SENT) "发给" else "来自"
                val outcome = when (record.status) {
                    Outcome.SUCCESS -> ""
                    Outcome.FAILED -> " · 失败"
                    Outcome.CANCELLED -> " · 已取消"
                }
                ListItem(
                    headlineContent = { Text(record.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            "$direction ${record.peerName ?: "对方"} · ${formatBytes(record.sizeBytes)}$outcome\n" +
                                time.format(Date(record.timestampMs)),
                        )
                    },
                    modifier = Modifier.fillMaxWidth().clickable {
                        record.uri?.let { context.openFile(it, record.mimeType) }
                    },
                )
            }
        }
    }
}
