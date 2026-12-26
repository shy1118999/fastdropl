package xin.shaohang.fastdrop.session

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.PowerManager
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
import xin.shaohang.fastdrop.core.IncomingSink
import xin.shaohang.fastdrop.core.LinkTransport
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
import xin.shaohang.fastdrop.net.HostAddressFinder
import xin.shaohang.fastdrop.net.NearbyDevice
import xin.shaohang.fastdrop.net.NearbySource
import xin.shaohang.fastdrop.net.NsdNearby
import xin.shaohang.fastdrop.net.SocketBinder
import xin.shaohang.fastdrop.net.VpnDetector
import xin.shaohang.fastdrop.net.WifiDirectNearby
import xin.shaohang.fastdrop.net.WifiJoiner
import xin.shaohang.fastdrop.service.TransferForegroundService
import xin.shaohang.fastdrop.ui.qr.QrBitmaps
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class TransferCoordinator(
    private val app: Application,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = TransferStateMachine()
    private val historyStore = HistoryStore(app)
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val nsdNearby = NsdNearby(app)
    private val wifiDirectNearby = WifiDirectNearby(app)

    private val _ui = MutableStateFlow(SessionUiState(vpnActive = VpnDetector.isVpnActive(app)))
    val ui: StateFlow<SessionUiState> = _ui

    private val cancelled = AtomicBoolean(false)
    private val linkGeneration = AtomicInteger(0)
    private var worker: Job? = null

    private var linkController: DirectLinkController? = null
    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var wifiJoiner: WifiJoiner? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sessionToken: ByteArray? = null
    private var pendingPicked: List<PickedFile> = emptyList()
    private var currentPayload: QrPayload? = null
    private var forceHotspot = false

    fun history(): List<HistoryRecord> = historyStore.list()

    fun refreshVpn() {
        _ui.update { it.copy(vpnActive = VpnDetector.isVpnActive(app)) }
    }

    fun openHistory() {
        stopNearbyDiscovery()
        _ui.update { it.copy(screen = AppScreen.HISTORY, nearbyDevices = emptyList()) }
    }

    fun backHome() {
        if (_ui.value.phase !in TERMINAL_OR_IDLE) {
            cancel()
        }
        stopNearbyDiscovery()
        cleanupNow()
        forceHotspot = false
        machine.dispatch(TransferEvent.RESET)
        _ui.value = SessionUiState(
            vpnActive = VpnDetector.isVpnActive(app),
        )
    }

    fun beginSend() {
        cancelled.set(false)
        forceHotspot = false
        stopNearbyDiscovery()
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
        forceHotspot = false
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_RECEIVE)
        _ui.value = SessionUiState(
            screen = AppScreen.SESSION,
            phase = TransferPhase.PERMISSIONS,
            role = TransferRole.RECEIVE,
            statusText = "请授予权限后选择附近设备或扫描二维码",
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
                    statusText = "可点选附近设备，或扫描对方二维码",
                    errorText = null,
                )
            }
            startNearbyDiscovery()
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
                statusText = if (forceHotspot) "正在准备临时 Wi-Fi 通道…" else "正在准备连接（优先同一局域网）…",
            )
        }
        startForeground()
        val generation = linkGeneration.incrementAndGet()
        worker = scope.launch {
            runSend(picked, preferLan = !forceHotspot, generation = generation)
        }
    }

    fun switchToHotspotChannel() {
        if (_ui.value.role != TransferRole.SEND) return
        if (_ui.value.phase != TransferPhase.WAITING_PEER && _ui.value.phase != TransferPhase.FAILED) return
        val picked = pendingPicked
        if (picked.isEmpty()) return
        forceHotspot = true
        val generation = linkGeneration.incrementAndGet()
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
        stopNearbyDiscovery()
        cleanupNow()
        cancelled.set(false)
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_SEND)
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        machine.dispatch(TransferEvent.FILES_PICKED)
        _ui.update {
            it.copy(
                screen = AppScreen.SESSION,
                phase = TransferPhase.PREPARING_LINK,
                role = TransferRole.SEND,
                pickedFiles = picked,
                statusText = "正在改用临时 Wi-Fi 通道…",
                errorText = null,
                qrBitmap = null,
                canSwitchToHotspot = false,
                linkTransport = null,
                nearbyDevices = emptyList(),
                keepScreenOn = true,
                vpnActive = VpnDetector.isVpnActive(app),
            )
        }
        startForeground()
        worker = scope.launch {
            runSend(picked, preferLan = false, generation = generation)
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
        connectWithPayload(payload, fromNearby = false)
    }

    fun onNearbySelected(device: NearbyDevice) {
        if (_ui.value.phase != TransferPhase.SCANNING) return
        val payload = device.payload
        if (payload == null) {
            _ui.update {
                it.copy(
                    errorText = "该 Wi-Fi Direct 设备尚未提供连接信息。请改用扫描发送方二维码，或让双方连同一 Wi-Fi 后从「附近设备」选择",
                )
            }
            return
        }
        connectWithPayload(payload, fromNearby = true)
    }

    private fun connectWithPayload(payload: QrPayload, fromNearby: Boolean) {
        stopNearbyDiscovery()
        machine.dispatch(TransferEvent.QR_SCANNED)
        sessionToken = payload.token
        currentPayload = payload
        val status = when {
            payload.transport == LinkTransport.LAN -> "正在通过同一局域网连接…"
            fromNearby -> "正在连接附近设备…"
            else -> "正在加入对方临时 Wi-Fi…"
        }
        _ui.update {
            it.copy(
                phase = TransferPhase.CONNECTING,
                statusText = status,
                errorText = null,
                linkTransport = payload.transport,
                nearbyDevices = emptyList(),
            )
        }
        startForeground()
        worker = scope.launch {
            runReceive(payload)
        }
    }

    fun cancel() {
        cancelled.set(true)
        stopNearbyDiscovery()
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
                canSwitchToHotspot = false,
            )
        }
        cleanupAsync()
    }

    private suspend fun runSend(
        picked: List<PickedFile>,
        preferLan: Boolean,
        generation: Int = linkGeneration.get(),
    ) {
        try {
            acquireLocks()
            val factory = DirectLinkFactory(app)
            val started = withContext(Dispatchers.IO) {
                if (preferLan) {
                    factory.startLanIfPossible() ?: factory.startHotspotOrP2p()
                } else {
                    factory.startHotspotOrP2p()
                }
            }
            linkController = started.controller
            val transport = started.info.toTransport()
            val token = QrPayload.randomToken()
            sessionToken = token

            // LAN: listen on all interfaces so peer can reach us; advertise LAN IP in QR/NSD.
            // Hotspot/P2P: bind to the softap/p2p address so VPN cannot steal the socket.
            val server = withContext(Dispatchers.IO) {
                if (transport == LinkTransport.LAN) {
                    SocketBinder.createServer(null)
                } else {
                    SocketBinder.createServer(started.info.hostIpv4)
                }
            }
            serverSocket = server
            val payload = QrPayload(
                ssid = started.info.ssid,
                passphrase = started.info.passphrase,
                hostIpv4 = started.info.hostIpv4,
                port = server.localPort,
                token = token,
                security = started.info.security,
                transport = transport,
            )
            currentPayload = payload
            val qrText = payload.encode()
            val bitmap = QrBitmaps.encode(qrText, 880)
            machine.dispatch(TransferEvent.LINK_READY)

            if (transport == LinkTransport.LAN) {
                nsdNearby.advertise(payload) { msg ->
                    _ui.update { state ->
                        if (state.errorText == null) state.copy(errorText = msg) else state
                    }
                }
            }

            val status = when (transport) {
                LinkTransport.LAN -> "同一局域网已就绪，等待对方点选本机或扫码…"
                LinkTransport.HOTSPOT -> "临时 Wi-Fi 已就绪，等待对方扫码连接…"
                LinkTransport.WIFI_DIRECT -> "Wi-Fi Direct 已就绪，等待对方扫码连接…"
            }
            _ui.update {
                it.copy(
                    phase = TransferPhase.WAITING_PEER,
                    qrBitmap = bitmap,
                    qrText = qrText,
                    usedP2pFallback = started.usedFallback,
                    linkTransport = transport,
                    canSwitchToHotspot = transport == LinkTransport.LAN,
                    statusText = status,
                    vpnActive = VpnDetector.isVpnActive(app),
                    errorText = null,
                )
            }
            TransferForegroundService.update(
                app,
                if (transport == LinkTransport.LAN) "等待局域网对方" else "等待对方连接",
            )

            val socket = withContext(Dispatchers.IO) {
                server.soTimeout = 0
                server.accept()
            }
            clientSocket = socket
            machine.dispatch(TransferEvent.WIFI_CONNECTED)
            _ui.update {
                it.copy(
                    phase = TransferPhase.HANDSHAKING,
                    statusText = "对方已连接，正在校验会话…",
                    canSwitchToHotspot = false,
                )
            }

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
                    canSwitchToHotspot = false,
                )
            }
        } catch (e: Exception) {
            if (generation != linkGeneration.get()) return
            handleFailure(e)
        } finally {
            if (generation == linkGeneration.get()) {
                nsdNearby.stopAdvertising()
                cleanupNow()
            }
        }
    }

    private suspend fun runReceive(payload: QrPayload) {
        val saved = mutableListOf<Pair<Uri, TransferProtocol.FileMeta>>()
        val store = ReceivedFileStore(app)
        try {
            acquireLocks()
            val network: Network? = if (payload.transport.needsWifiJoin()) {
                _ui.update {
                    it.copy(statusText = "请在系统弹窗中允许连接临时 Wi-Fi…")
                }
                val joiner = WifiJoiner(app)
                wifiJoiner = joiner
                withContext(Dispatchers.IO) {
                    joiner.joinBestEffort(payload, timeoutMs = 40_000L)
                }.also {
                    SocketBinder.bindProcess(connectivity, it)
                }
            } else {
                // Same LAN: stay on current Wi-Fi; prefer binding sockets to the Wi-Fi Network
                // so VPN tunnels do not swallow the TCP connection.
                HostAddressFinder.findWifiNetwork(app).also { wifiNet ->
                    if (wifiNet != null) {
                        SocketBinder.bindProcess(connectivity, wifiNet)
                    }
                }
            }

            machine.dispatch(TransferEvent.WIFI_CONNECTED)
            _ui.update {
                it.copy(
                    phase = TransferPhase.HANDSHAKING,
                    statusText = if (payload.transport == LinkTransport.LAN) {
                        "正在连接发送方 ${payload.hostIpv4}:${payload.port}…"
                    } else {
                        "已加入临时网络，正在连接发送方…"
                    },
                )
            }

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
            handleFailure(e, payload)
        } finally {
            store.abandonAll()
            cleanupNow()
        }
    }

    private fun connectWithRetry(network: Network?, payload: QrPayload): Socket {
        var last: Exception? = null
        val attempts = if (payload.transport == LinkTransport.LAN) 10 else 8
        repeat(attempts) { attempt ->
            if (cancelled.get()) throw TransferCancelledException()
            try {
                return SocketBinder.connect(network, payload.hostIpv4, payload.port, 6_000)
            } catch (e: Exception) {
                last = e
                Thread.sleep(350L * (attempt + 1))
            }
        }
        val hint = when (payload.transport) {
            LinkTransport.LAN ->
                "无法连上发送方 ${payload.hostIpv4}:${payload.port}。请确认双方已连同一 Wi-Fi，关闭 VPN 后重试；若不在同一网络，请让发送方点「改用临时 Wi-Fi」后再扫码"
            else ->
                "已加入临时网络但无法连上发送方。请靠近对方、关闭 VPN 后重试，或重新扫码"
        }
        throw IllegalStateException(hint, last)
    }

    private fun startNearbyDiscovery() {
        val merged = linkedMapOf<String, NearbyDevice>()
        fun publish() {
            _ui.update { it.copy(nearbyDevices = merged.values.toList()) }
        }
        nsdNearby.startDiscovery { devices ->
            merged.entries.removeIf { it.value.source == NearbySource.LAN_NSD }
            devices.forEach { merged[it.id] = it }
            publish()
        }
        wifiDirectNearby.start { devices ->
            merged.entries.removeIf { it.value.source == NearbySource.WIFI_DIRECT }
            devices.forEach { merged[it.id] = it }
            publish()
        }
    }

    private fun stopNearbyDiscovery() {
        try {
            nsdNearby.stopDiscovery()
        } catch (_: Exception) {
        }
        try {
            wifiDirectNearby.stop()
        } catch (_: Exception) {
        }
        try {
            nsdNearby.stopAdvertising()
        } catch (_: Exception) {
        }
    }

    private fun handleFailure(e: Exception, payload: QrPayload? = currentPayload) {
        if (
            cancelled.get() ||
            e is TransferCancelledException ||
            e.cause is TransferCancelledException ||
            e is CancellationException
        ) {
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
        val base = humanizeError(e, payload)
        val message = if (vpn) {
            "$base\n\n检测到 VPN 已开启。请把「面对面快传」加入 VPN 绕过/黑名单，或暂时暂停 VPN 后重试。"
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
        val canSwitch = _ui.value.role == TransferRole.SEND &&
            pendingPicked.isNotEmpty() &&
            (payload?.transport == LinkTransport.LAN || _ui.value.linkTransport == LinkTransport.LAN)
        _ui.update {
            it.copy(
                phase = TransferPhase.FAILED,
                statusText = "传输未完成",
                errorText = message,
                vpnActive = vpn,
                keepScreenOn = false,
                canSwitchToHotspot = canSwitch,
            )
        }
    }

    private fun humanizeError(e: Exception, payload: QrPayload?): String {
        val raw = e.message?.ifBlank { null }
        if (raw != null && raw.any { it.code > 127 }) {
            // Already a Chinese / user-facing message from lower layers.
            return raw
        }
        return when {
            payload?.transport == LinkTransport.LAN ->
                raw ?: "局域网连接失败。请确认双方在同一 Wi-Fi；否则请让发送方改用临时 Wi-Fi 后再扫码"
            payload?.transport?.needsWifiJoin() == true ->
                raw ?: "临时 Wi-Fi 连接失败。请允许系统连接弹窗，关闭 VPN 后重试"
            else -> raw ?: "传输失败"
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
            nsdNearby.stopAdvertising()
        } catch (_: Exception) {
        }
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
        currentPayload = null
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
