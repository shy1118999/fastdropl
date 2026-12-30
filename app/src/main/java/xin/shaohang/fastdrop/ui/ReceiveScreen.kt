package xin.shaohang.fastdrop.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.core.formatBytes
import xin.shaohang.fastdrop.net.Radios
import xin.shaohang.fastdrop.session.ReceiveSession
import xin.shaohang.fastdrop.session.ReceiveState

@Composable
fun ReceiveScreen(session: ReceiveSession, onClose: () -> Unit, onRetry: () -> Unit) {
    val state by session.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    BackHandler { if (state !is ReceiveState.Receiving) onClose() }

    Page(title = "接收", onBack = onClose.takeUnless { state is ReceiveState.Receiving }) {
        when (val current = state) {
            is ReceiveState.Searching -> Searching(session, current)
            is ReceiveState.Connecting -> {
                KeepScreenOn()
                Busy(current.message)
            }
            ReceiveState.NeedWifi -> {
                ResultHeader(false, "请打开 Wi-Fi")
                Text("连接对方的热点需要 Wi-Fi，打开后会自动继续。", textAlign = TextAlign.Center)
                PrimaryButton("打开 Wi-Fi") { context.openWifiSettings() }
            }
            ReceiveState.NeedLocation -> {
                ResultHeader(false, "请打开位置开关")
                Text("这台手机的系统版本需要打开位置开关才能连接热点，打开后会自动继续。", textAlign = TextAlign.Center)
                PrimaryButton("去打开") { context.openLocationSettings() }
            }
            is ReceiveState.Receiving -> {
                KeepScreenOn()
                TransferProgressView("正在接收 ${current.peer} 发来的内容", current.progress, onClose)
            }
            is ReceiveState.Done -> {
                // A message is always sent on its own.
                val message = current.files.singleOrNull()?.text
                if (message != null) {
                    ResultHeader(true, "收到 ${current.peer} 的文字")
                    MessageText(message, Modifier.weight(1f, fill = false))
                    PrimaryButton("复制") { context.copyText(message) }
                    TextButton(onClick = onClose) { Text("完成") }
                } else {
                    ResultHeader(true, "收到 ${current.files.size} 个文件")
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        items(current.files) { file ->
                            ListItem(
                                headlineContent = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(formatBytes(file.size)) },
                                leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
                                modifier = Modifier.clickable {
                                    file.uri?.let { context.openFile(it.toString(), file.mime) }
                                },
                            )
                        }
                    }
                    TextButton(onClick = { context.openReceiveFolder() }) { Text("打开保存目录") }
                    PrimaryButton("完成", onClose)
                }
            }
            is ReceiveState.Failed -> {
                ResultHeader(false, "没有接收成功")
                Text(current.message, textAlign = TextAlign.Center)
                PrimaryButton("重试", onRetry)
                TextButton(onClick = onClose) { Text("返回首页") }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Searching(
    session: ReceiveSession,
    state: ReceiveState.Searching,
) {
    val context = LocalContext.current
    val camera = polled { Permissions.granted(context, Manifest.permission.CAMERA) }
    val bluetoothOn = polled { Radios.isBluetoothOn(context) }
    val needsLocation = polled { Radios.locationSwitchMissing(context) }
    val enableBluetooth = rememberEnableBluetooth()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (camera) {
            QrScanner(session::scanned, Modifier.fillMaxSize())
        } else {
            TextButton(onClick = { context.openAppSettings() }) { Text("允许使用相机后可扫码") }
        }
    }
    Text(state.notice ?: "扫对方屏幕上的二维码，或在下面点选对方")

    if (Radios.hasBluetoothLe(context) && !bluetoothOn) {
        Hint("打开蓝牙才能发现不同网络的对方", "打开", enableBluetooth)
    } else if (needsLocation) {
        Hint("蓝牙扫描需要打开位置开关", "去打开") { context.openLocationSettings() }
    }

    LazyColumn(Modifier.fillMaxWidth().height(160.dp)) {
        if (state.senders.isEmpty()) {
            item {
                Text(
                    "正在查找… 对方点「发送」并选好文件后会出现在这里",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(state.senders, key = { it.sessionId }) { sender ->
            ListItem(
                headlineContent = { Text(sender.name) },
                supportingContent = { Text(if (sender.lanInvite != null) "同一 Wi-Fi" else "蓝牙附近") },
                leadingContent = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
                modifier = Modifier.clickable { session.select(sender) },
            )
        }
    }
}
