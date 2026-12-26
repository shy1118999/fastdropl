package xin.shaohang.fastdrop.session

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.PowerManager
import xin.shaohang.fastdrop.core.IncomingSink
import xin.shaohang.fastdrop.core.QrPayload
import xin.shaohang.fastdrop.core.TransferCancelledException
import xin.shaohang.fastdrop.core.TransferEngine
import xin.shaohang.fastdrop.core.TransferEvent
import xin.shaohang.fastdrop.core.TransferPhase
import xin.shaohang.fastdrop.core.TransferProtocol
import xin.shaohang.fastdrop.core.TransferRole
import xin.shaohang.fastdrop.core.TransferStateMachine
import xin.shaohang.fastdrop.data.HistoryDirection
import xin.shaohang.fastdrop.data.HistoryRecord
import xin.shaohang.fastdrop.data.HistoryStatus
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.OutgoingFiles
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.data.ReceivedFileStore
import xin.shaohang.fastdrop.net.DirectLinkController
import xin.shaohang.fastdrop.net.DirectLinkFactory
import xin.shaohang.fastdrop.net.SocketBinder
import xin.shaohang.fastdrop.net.VpnDetector
import xin.shaohang.fastdrop.net.WifiJoiner
import xin.shaohang.fastdrop.service.TransferForegroundService
import xin.shaohang.fastdrop.ui.qr.QrBitmaps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class TransferCoordinator(
    private val app: Application,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = TransferStateMachine()
    private val historyStore = HistoryStore(app)
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _ui = MutableStateFlow(SessionUiState(vpnActive = VpnDetector.isVpnActive(app)))
    val ui: StateFlow<SessionUiState> = _ui

    private val cancelled = AtomicBoolean(false)
    private var worker: Job? = null

    private var linkController: DirectLinkController? = null
    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var wifiJoiner: WifiJoiner? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sessionToken: ByteArray? = null
    private var pendingPicked: List<PickedFile> = emptyList()

    fun history(): List<HistoryRecord> = historyStore.list()

    fun refreshVpn() {
        _ui.update { it.copy(vpnActive = VpnDetector.isVpnActive(app)) }
    }

    fun openHistory() {
        _ui.update { it.copy(screen = AppScreen.HISTORY) }
    }

    fun backHome() {
        if (_ui.value.phase !in TERMINAL_OR_IDLE) {
            cancel()
        }
        cleanupNow()
        machine.dispatch(TransferEvent.RESET)
        _ui.value = SessionUiState(
            vpnActive = VpnDetector.isVpnActive(app),
        )
    }

    fun beginSend() {
        cancelled.set(false)
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_SEND)
        _ui.value = SessionUiState(
            screen = AppScreen.SESSION,
            phase = TransferPhase.PERMISSIONS,
            role = TransferRole.SEND,
            statusText = "请授予权限后选择文件",
            vpnActive = VpnDetector.isVpnActive(app),
            keepScreenOn = true,
        )
    }

    fun beginReceive() {
        cancelled.set(false)
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_RECEIVE)
        _ui.value = SessionUiState(
            screen = AppScreen.SESSION,
            phase = TransferPhase.PERMISSIONS,
            role = TransferRole.RECEIVE,
            statusText = "请授予权限后扫描二维码",
            vpnActive = VpnDetector.isVpnActive(app),
            keepScreenOn = true,
        )
    }

    fun onPermissionsResult(granted: Boolean) {
        if (!granted) {
            machine.dispatch(TransferEvent.PERMISSIONS_DENIED)
            fail("未授予必要权限，无法开始传输")
            return
        }
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        val role = machine.state.role
        if (role == TransferRole.SEND) {
            _ui.update {
                it.copy(
                    phase = TransferPhase.PICKING_FILES,
                    statusText = "请选择要发送的文件",
                    errorText = null,
                )
            }
        } else {
            _ui.update {
                it.copy(
                    phase = TransferPhase.SCANNING,
                    statusText = "请扫描对方二维码",
                    errorText = null,
                )
            }
        }
    }

    fun onFilesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) {
            machine.dispatch(TransferEvent.FILES_PICK_CANCELLED)
            backHome()
            return
        }
        val picked = OutgoingFiles.resolve(app.contentResolver, uris)
        pendingPicked = picked
        machine.dispatch(TransferEvent.FILES_PICKED)
        _ui.update {
            it.copy(
                phase = TransferPhase.PREPARING_LINK,
                pickedFiles = picked,
                statusText = "正在准备临时直连通道…",
            )
        }
        startForeground()
        worker = scope.launch {
            runSend(picked)
        }
    }

    fun onQrText(raw: String) {
        if (_ui.value.phase != TransferPhase.SCANNING) return
        val payload = QrPayload.tryDecode(raw)
        if (payload == null) {
            machine.dispatch(TransferEvent.QR_INVALID, "无法识别该二维码")
            _ui.update { it.copy(errorText = "无法识别该二维码，请扫描「面对面快传」发送页上的码") }
            return
        }
        machine.dispatch(TransferEvent.QR_SCANNED)
        sessionToken = payload.token
        _ui.update {
            it.copy(
                phase = TransferPhase.CONNECTING,
                statusText = "正在加入对方直连网络…",
                errorText = null,
            )
        }
        startForeground()
        worker = scope.launch {
            runReceive(payload)
        }
    }

    fun cancel() {
        cancelled.set(true)
        try {
            clientSocket?.close()
        } catch (_: Exception) {
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        worker?.cancel()
        machine.dispatch(TransferEvent.CANCEL)
        recordOutcome(HistoryStatus.CANCELLED)
        _ui.update {
            it.copy(
                phase = TransferPhase.CANCELLED,
                statusText = "已取消",
                errorText = null,
                keepScreenOn = false,
            )
        }
        cleanupAsync()
    }

    private suspend fun runSend(picked: List<PickedFile>) {
        try {
            acquireLocks()
            val started = withContext(Dispatchers.IO) {
                DirectLinkFactory(app).startBestEffort()
            }
            linkController = started.controller
            val token = QrPayload.randomToken()
            sessionToken = token
            val server = withContext(Dispatchers.IO) {
                SocketBinder.createServer(started.info.hostIpv4)
            }
            serverSocket = server
            val payload = QrPayload(
                ssid = started.info.ssid,
                passphrase = started.info.passphrase,
                hostIpv4 = started.info.hostIpv4,
                port = server.localPort,
                token = token,
                security = started.info.security,
            )
            val qrText = payload.encode()
            val bitmap = QrBitmaps.encode(qrText, 880)
            machine.dispatch(TransferEvent.LINK_READY)
            _ui.update {
                it.copy(
                    phase = TransferPhase.WAITING_PEER,
                    qrBitmap = bitmap,
                    qrText = qrText,
                    usedP2pFallback = started.usedFallback,
                    statusText = "等待对方扫码连接…",
                    vpnActive = VpnDetector.isVpnActive(app),
                )
            }
            TransferForegroundService.update(app, "等待对方连接")

            val socket = withContext(Dispatchers.IO) {
                server.soTimeout = 0
                server.accept()
            }
            clientSocket = socket
            machine.dispatch(TransferEvent.WIFI_CONNECTED)
            _ui.update { it.copy(phase = TransferPhase.HANDSHAKING, statusText = "对方已连接，正在校验会话…") }

            val outgoing = OutgoingFiles.toOutgoing(app.contentResolver, picked)
            machine.dispatch(TransferEvent.HANDSHAKE_OK)
            _ui.update { it.copy(phase = TransferPhase.TRANSFERRING, statusText = "正在传输") }
            TransferForegroundService.update(app, "正在传输文件")

            withContext(Dispatchers.IO) {
                TransferEngine.send(
                    socket = socket,
                    token = token,
                    files = outgoing,
                    cancelled = { cancelled.get() },
                    listener = { progress ->
                        _ui.update { state ->
                            state.copy(
                                phase = TransferPhase.TRANSFERRING,
                                progress = progress,
                                statusText = "正在发送 ${progress.fileName}",
                            )
                        }
                    },
                )
            }
            machine.dispatch(TransferEvent.TRANSFER_DONE)
            recordSendSuccess(picked)
            _ui.update {
                it.copy(
                    phase = TransferPhase.SUCCESS,
                    statusText = "发送完成",
                    keepScreenOn = false,
                    qrBitmap = null,
                )
            }
        } catch (e: Exception) {
            handleFailure(e)
        } finally {
            cleanupNow()
        }
    }

    private suspend fun runReceive(payload: QrPayload) {
        val saved = mutableListOf<Pair<Uri, TransferProtocol.FileMeta>>()
        val store = ReceivedFileStore(app)
        try {
            acquireLocks()
            val joiner = WifiJoiner(app)
            wifiJoiner = joiner
            val network: Network = withContext(Dispatchers.IO) {
                joiner.join(payload)
            }
            SocketBinder.bindProcess(connectivity, network)
            machine.dispatch(TransferEvent.WIFI_CONNECTED)
            _ui.update { it.copy(phase = TransferPhase.HANDSHAKING, statusText = "已加入直连网络，正在连接发送方…") }

            val socket = withContext(Dispatchers.IO) {
                connectWithRetry(network, payload)
            }
            clientSocket = socket
            machine.dispatch(TransferEvent.HANDSHAKE_OK)
            _ui.update { it.copy(phase = TransferPhase.TRANSFERRING, statusText = "正在接收") }
            TransferForegroundService.update(app, "正在传输文件")

            withContext(Dispatchers.IO) {
                TransferEngine.receive(
                    socket = socket,
                    token = payload.token,
                    cancelled = { cancelled.get() },
                    listener = { progress ->
                        _ui.update { state ->
                            state.copy(
                                phase = TransferPhase.TRANSFERRING,
                                progress = progress,
                                statusText = "正在接收 ${progress.fileName}",
                            )
                        }
                    },
                    sink = object : IncomingSink {
                        private var currentUri: Uri? = null

                        override fun openOutput(meta: TransferProtocol.FileMeta) =
                            store.openOutput(meta.name, meta.mime).also { currentUri = it.first }.second

                        override fun onFileSaved(
                            meta: TransferProtocol.FileMeta,
                            sha256: ByteArray,
                            bytes: Long,
                        ) {
                            val uri = currentUri ?: return
                            currentUri = null
                            store.finish(uri, success = true)
                            saved += uri to meta
                            historyStore.add(
                                HistoryRecord(
                                    id = historyStore.newId(),
                                    fileName = meta.name,
                                    sizeBytes = bytes,
                                    timestampMs = System.currentTimeMillis(),
                                    direction = HistoryDirection.RECEIVED,
                                    status = HistoryStatus.SUCCESS,
                                    savedUri = uri.toString(),
                                    mimeType = meta.mime,
                                ),
                            )
                        }

                        override fun onFileFailed(meta: TransferProtocol.FileMeta, reason: String) {
                            val uri = currentUri
                            currentUri = null
                            uri?.let { store.finish(it, success = false) }
                        }
                    },
                )
            }
            machine.dispatch(TransferEvent.TRANSFER_DONE)
            _ui.update {
                it.copy(
                    phase = TransferPhase.SUCCESS,
                    statusText = "接收完成，文件已保存到 下载/面对面快传",
                    savedUris = saved.map { pair -> pair.first },
                    keepScreenOn = false,
                )
            }
        } catch (e: Exception) {
            handleFailure(e)
        } finally {
            store.abandonAll()
            cleanupNow()
        }
    }

    private fun connectWithRetry(network: Network, payload: QrPayload): Socket {
        var last: Exception? = null
        repeat(8) { attempt ->
            if (cancelled.get()) throw TransferCancelledException()
            try {
                return SocketBinder.connect(network, payload.hostIpv4, payload.port, 8_000)
            } catch (e: Exception) {
                last = e
                Thread.sleep(400L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("无法连接发送方")
    }

    private fun handleFailure(e: Exception) {
        if (
            cancelled.get() ||
            e is TransferCancelledException ||
            e.cause is TransferCancelledException ||
            e is CancellationException
        ) {
            // cancel() may already have moved UI to CANCELLED; avoid flipping to FAILED.
            if (_ui.value.phase != TransferPhase.CANCELLED) {
                machine.dispatch(TransferEvent.CANCEL)
                recordOutcome(HistoryStatus.CANCELLED)
                _ui.update {
                    it.copy(
                        phase = TransferPhase.CANCELLED,
                        statusText = "已取消",
                        keepScreenOn = false,
                    )
                }
            }
            return
        }
        val vpn = VpnDetector.isVpnActive(app)
        val base = e.message?.ifBlank { null } ?: "传输失败"
        val message = if (vpn) {
            "$base\n\n当前连接失败，且检测到 VPN 已开启。请把「面对面快传」加入 VPN 绕过/黑名单，或暂时暂停 VPN 后重试。本应用会尽量把传输流量绑定到临时直连网络，但部分 VPN 仍可能拦截。"
        } else {
            base
        }
        machine.dispatch(TransferEvent.TRANSFER_FAILED, message)
        if (machine.state.phase != TransferPhase.FAILED) {
            machine.dispatch(TransferEvent.LINK_FAILED, message)
            machine.dispatch(TransferEvent.WIFI_FAILED, message)
            machine.dispatch(TransferEvent.HANDSHAKE_FAILED, message)
        }
        recordOutcome(HistoryStatus.FAILED)
        _ui.update {
            it.copy(
                phase = TransferPhase.FAILED,
                statusText = "传输未完成",
                errorText = message,
                vpnActive = vpn,
                keepScreenOn = false,
            )
        }
    }

    private fun fail(message: String) {
        _ui.update {
            it.copy(
                phase = TransferPhase.FAILED,
                statusText = "传输未完成",
                errorText = message,
                keepScreenOn = false,
            )
        }
    }

    private fun recordSendSuccess(picked: List<PickedFile>) {
        val now = System.currentTimeMillis()
        historyStore.addAll(
            picked.map { file ->
                HistoryRecord(
                    id = historyStore.newId(),
                    fileName = file.name,
                    sizeBytes = file.size.coerceAtLeast(0L),
                    timestampMs = now,
                    direction = HistoryDirection.SENT,
                    status = HistoryStatus.SUCCESS,
                    savedUri = file.uri.toString(),
                    mimeType = file.mime,
                )
            },
        )
    }

    private fun recordOutcome(status: HistoryStatus) {
        val role = _ui.value.role ?: return
        if (_ui.value.phase == TransferPhase.SUCCESS) return
        val files = pendingPicked
        if (role == TransferRole.SEND && files.isNotEmpty() && status != HistoryStatus.SUCCESS) {
            val now = System.currentTimeMillis()
            historyStore.addAll(
                files.map { file ->
                    HistoryRecord(
                        id = historyStore.newId(),
                        fileName = file.name,
                        sizeBytes = file.size.coerceAtLeast(0L),
                        timestampMs = now,
                        direction = HistoryDirection.SENT,
                        status = status,
                        savedUri = file.uri.toString(),
                        mimeType = file.mime,
                    )
                },
            )
            pendingPicked = emptyList()
        }
    }

    private fun startForeground() {
        val intent = Intent(app, TransferForegroundService::class.java)
        app.startForegroundService(intent)
    }

    private fun acquireLocks() {
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fastdrop-wifi").apply {
            setReferenceCounted(false)
            acquire()
        }
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fastdrop:transfer").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
    }

    private fun cleanupAsync() {
        scope.launch(Dispatchers.IO) { cleanupNow() }
    }

    @Synchronized
    private fun cleanupNow() {
        try {
            clientSocket?.close()
        } catch (_: Exception) {
        }
        clientSocket = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            linkController?.stop()
        } catch (_: Exception) {
        }
        linkController = null
        try {
            wifiJoiner?.release()
        } catch (_: Exception) {
        }
        wifiJoiner = null
        SocketBinder.bindProcess(connectivity, null)
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            TransferForegroundService.stop(app)
        } catch (_: Exception) {
        }
        sessionToken = null
    }

    companion object {
        private val TERMINAL_OR_IDLE = setOf(
            TransferPhase.IDLE,
            TransferPhase.SUCCESS,
            TransferPhase.FAILED,
            TransferPhase.CANCELLED,
            TransferPhase.PERMISSIONS,
            TransferPhase.PICKING_FILES,
            TransferPhase.SCANNING,
        )
    }
}
