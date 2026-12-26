package xin.shaohang.fastdrop.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.session.ReceiveSession
import xin.shaohang.fastdrop.session.SendSession
import xin.shaohang.fastdrop.session.SessionManager

/** [shared] holds files handed over by another app's share sheet. */
@Composable
fun App(sessions: SessionManager, shared: List<Uri>, onSharedConsumed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by sessions.session.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val gate = rememberPermissionGate()

    fun send(uris: List<Uri>) {
        if (sessions.session.value?.transferring == true) {
            context.toast("正在传输中，完成后再分享")
            return
        }
        scope.launch {
            val files = withContext(Dispatchers.IO) { PickedFile.resolve(context.contentResolver, uris) }
            if (files.isEmpty()) context.toast("无法读取选中的文件") else sessions.send(files)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        // Keeps sent files openable from history after a restart.
        uris.forEach {
            runCatching {
                context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        if (uris.isNotEmpty()) send(uris)
    }

    LaunchedEffect(shared) {
        if (shared.isNotEmpty()) {
            val uris = shared
            onSharedConsumed()
            gate(Permissions.send()) { send(uris) }
        }
    }

    when (val current = session) {
        is SendSession -> key(current) {
            SendScreen(current, onClose = sessions::end, onRetry = { sessions.send(current.files) })
        }
        is ReceiveSession -> key(current) {
            ReceiveScreen(current, onClose = sessions::end, onRetry = sessions::receive)
        }
        null -> if (showHistory) {
            HistoryScreen(sessions.history) { showHistory = false }
        } else {
            HomeScreen(
                displayName = sessions.displayName,
                onSend = { gate(Permissions.send()) { picker.launch(arrayOf("*/*")) } },
                onReceive = { gate(Permissions.receive()) { sessions.receive() } },
                onHistory = { showHistory = true },
            )
        }
    }
}
