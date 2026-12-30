package xin.shaohang.fastdrop.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.core.formatBytes
import xin.shaohang.fastdrop.net.Radios
import xin.shaohang.fastdrop.session.HotspotState
import xin.shaohang.fastdrop.session.SendSession
import xin.shaohang.fastdrop.session.SendState

@Composable
fun SendScreen(session: SendSession, onClose: () -> Unit, onRetry: () -> Unit) {
    val state by session.state.collectAsStateWithLifecycle()
    val message = session.files.singleOrNull()?.text
    val summary = if (message != null) {
        "一段文字 · ${message.codePointCount(0, message.length)} 字"
    } else {
        "${session.files.size} 个文件 · " + formatBytes(session.files.sumOf { it.size.coerceAtLeast(0) })
    }
    // Leaving mid-transfer by accident would be costly, so back is ignored then.
    BackHandler { if (state !is SendState.Sending) onClose() }

    Page(title = "发送", onBack = onClose.takeUnless { state is SendState.Sending }) {
        when (val current = state) {
            SendState.Preparing -> Busy("正在准备…")
            is SendState.Waiting -> {
                KeepScreenOn()
                Waiting(session, current, summary)
            }
            is SendState.Sending -> {
                KeepScreenOn()
                TransferProgressView("正在发给 ${current.peer}", current.progress, onClose)
            }
            is SendState.Done -> {
                ResultHeader(true, "已发送给 ${current.peer}")
                Text(summary)
                PrimaryButton("完成", onClose)
                TextButton(onClick = onRetry) { Text("再发给别人") }
            }
            is SendState.Failed -> {
                ResultHeader(false, "没有发送成功")
                Text(current.message, textAlign = TextAlign.Center)
                PrimaryButton("重试", onRetry)
                TextButton(onClick = onClose) { Text("返回首页") }
            }
        }
    }
}

@Composable
private fun Waiting(session: SendSession, state: SendState.Waiting, summary: String) {
    val context = LocalContext.current
    val bluetoothOn = polled { Radios.isBluetoothOn(context) }
    val hasBluetooth = Radios.hasBluetoothLe(context)
    val needsLocation = polled { Radios.locationSwitchMissing(context) }
    val enableBluetooth = rememberEnableBluetooth()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("让对方点「接收」，扫这个码", style = MaterialTheme.typography.titleMedium)
        Box(Modifier.widthIn(max = 280.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
            // A code made while the hotspot is starting would lack its credentials.
            if (state.hotspot == HotspotState.Starting) {
                CircularProgressIndicator()
            } else {
                QrCode(state.code, Modifier.fillMaxSize())
            }
        }
        Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant)

        when (val hotspot = state.hotspot) {
            HotspotState.On -> Text("热点已开启，对方不在同一 Wi-Fi 也能连")
            HotspotState.Starting -> Text("正在开启热点…")
            is HotspotState.Off -> Hint(
                hotspot.problem?.let { "热点没有开启：$it" }
                    ?: if (state.onLan) "对方需和你在同一 Wi-Fi，否则请开启热点" else "当前没有可用网络，请开启热点",
                "开启热点",
                session::enableHotspot,
            )
        }
        if (needsLocation) Hint("开启热点需要打开位置开关", "去打开") { context.openLocationSettings() }
        if (hasBluetooth && !bluetoothOn) {
            Hint("打开蓝牙后，对方可在列表里直接点你", "打开", enableBluetooth)
        }
    }

    state.requester?.let { peer ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("发给「$peer」？") },
            text = { Text("对方从附近列表选择了你，想接收 $summary。") },
            confirmButton = { TextButton(onClick = { session.answer(true) }) { Text("允许") } },
            dismissButton = { TextButton(onClick = { session.answer(false) }) { Text("拒绝") } },
        )
    }
}
