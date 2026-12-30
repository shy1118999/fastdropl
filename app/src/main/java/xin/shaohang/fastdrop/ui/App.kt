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

@Composable
fun App(sessions: SessionManager, request: Request?, onRequestConsumed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by sessions.session.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var writing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val gate = rememberPermissionGate()

    /** Replacing a session mid-transfer would lose it. */
    fun busy(): Boolean {
        val transferring = sessions.session.value?.transferring == true
        if (transferring) context.toast("正在传输中，完成后再试")
        return transferring
    }

    fun send(uris: List<Uri>) {
        if (busy()) return
        scope.launch {
            val files = withContext(Dispatchers.IO) { PickedFile.resolve(context.contentResolver, uris) }
            if (files.isEmpty()) context.toast("无法读取选中的文件") else sessions.send(files)
        }
    }

    fun sendText(content: String) {
        if (!busy()) sessions.send(listOf(PickedFile.text(content)))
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

    fun pickFiles() = gate(Permissions.send()) { picker.launch(arrayOf("*/*")) }

    fun receive() = gate(Permissions.receive()) { sessions.receive() }

    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        onRequestConsumed()
        when (request) {
            is Request.Files -> gate(Permissions.send()) { send(request.uris) }
            is Request.Text -> gate(Permissions.send()) { sendText(request.content) }
            Request.PickFiles -> if (!busy()) {
                showHistory = false
                writing = false
                pickFiles()
            }
            Request.Receive -> if (!busy()) {
                showHistory = false
                writing = false
                receive()
            }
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
        } else if (writing) {
            TextScreen(
                draft = draft,
                onDraft = { draft = it },
                onSend = {
                    gate(Permissions.send()) {
                        sendText(draft.trim())
                        writing = false
                        draft = ""
                    }
                },
                onBack = { writing = false },
            )
        } else {
            HomeScreen(
                displayName = sessions.displayName,
                onSend = { pickFiles() },
                onSendText = { writing = true },
                onReceive = { receive() },
                onHistory = { showHistory = true },
            )
        }
    }
}
