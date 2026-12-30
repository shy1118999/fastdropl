package xin.shaohang.fastdrop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import xin.shaohang.fastdrop.core.formatBytes
import xin.shaohang.fastdrop.data.Direction
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.Outcome

@Composable
fun HistoryScreen(history: HistoryStore, onBack: () -> Unit) {
    val records by history.records.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    var confirmClear by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)

    Page(title = "传输记录", onBack = onBack) {
        Row {
            TextButton(onClick = { context.openReceiveFolder() }) { Text("打开接收目录") }
            if (records.isNotEmpty()) {
                TextButton(onClick = { confirmClear = true }) { Text("清空记录") }
            }
        }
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
                    headlineContent = {
                        Text(record.text ?: record.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = {
                        Icon(
                            if (record.text != null) Icons.AutoMirrored.Filled.Notes else Icons.Default.Description,
                            contentDescription = if (record.text != null) "文字" else "文件",
                        )
                    },
                    supportingContent = {
                        Text(
                            "$direction ${record.peerName ?: "对方"} · ${formatBytes(record.sizeBytes)}$outcome\n" +
                                time.format(Date(record.timestampMs)),
                        )
                    },
                    trailingContent = {
                        IconButton(onClick = { history.remove(record.id) }) {
                            Icon(Icons.Default.Close, contentDescription = "删除这条记录")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (record.text != null) {
                            reading = record.text
                        } else {
                            record.uri?.let { context.openFile(it, record.mimeType) }
                        }
                    },
                )
            }
        }
    }

    reading?.let { message ->
        AlertDialog(
            onDismissRequest = { reading = null },
            title = { Text("文字内容") },
            text = { MessageText(message) },
            confirmButton = {
                TextButton(onClick = {
                    context.copyText(message)
                    reading = null
                }) { Text("复制") }
            },
            dismissButton = { TextButton(onClick = { reading = null }) { Text("关闭") } },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空传输记录？") },
            text = { Text("文字内容会一起删除，收到的文件不会删除。") },
            confirmButton = {
                TextButton(onClick = {
                    history.clear()
                    confirmClear = false
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}
