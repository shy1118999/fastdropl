package xin.shaohang.fastdrop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import xin.shaohang.fastdrop.R
import xin.shaohang.fastdrop.data.DisplayName
import xin.shaohang.fastdrop.net.LocalNetworks

@Composable
fun HomeScreen(
    displayName: DisplayName,
    onSend: () -> Unit,
    onSendText: () -> Unit,
    onReceive: () -> Unit,
    onHistory: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(displayName.current()) }
    var draft by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        // A vector: painterResource cannot load layer-lists.
        Image(
            painterResource(R.drawable.ic_logo),
            contentDescription = null,
            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(22.dp)),
        )
        Spacer(Modifier.height(12.dp))
        Text("递一下", style = MaterialTheme.typography.headlineLarge)
        TextButton(onClick = { draft = name }) {
            Text("我是 $name")
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Default.Edit, contentDescription = "修改名称", modifier = Modifier.size(16.dp))
        }
        if (polled { LocalNetworks.isVpnActive(context) }) {
            Hint("VPN 正在运行，可能拦截本地传输，建议先关闭。")
        }
        Spacer(Modifier.weight(1f))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = onSend, modifier = Modifier.fillMaxWidth().height(88.dp), shape = BigShape) {
                BigLabel(Icons.AutoMirrored.Filled.Send, "发送")
            }
            FilledTonalButton(onClick = onReceive, modifier = Modifier.fillMaxWidth().height(88.dp), shape = BigShape) {
                BigLabel(Icons.Default.Download, "接收")
            }
            OutlinedButton(onClick = onSendText, modifier = Modifier.fillMaxWidth().height(56.dp), shape = BigShape) {
                Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text("发送文字", style = MaterialTheme.typography.titleMedium)
            }
        }
        Spacer(Modifier.weight(1f))
        Row {
            TextButton(onClick = onHistory) {
                Icon(Icons.Default.History, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("传输记录")
            }
            Spacer(Modifier.width(16.dp))
            TextButton(onClick = { context.openReceiveFolder() }) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("收到的文件")
            }
        }
    }

    draft?.let { value ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = { Text("对方看到的名称") },
            text = {
                OutlinedTextField(value, { draft = it.take(DisplayName.MAX_LENGTH) }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    name = displayName.save(value)
                    draft = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { draft = null }) { Text("取消") } },
        )
    }
}

private val BigShape = RoundedCornerShape(24.dp)

@Composable
private fun BigLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
    Spacer(Modifier.width(14.dp))
    Text(text, style = MaterialTheme.typography.headlineSmall)
}
