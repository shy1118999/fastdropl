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
import xin.shaohang.fastdrop.data.DisplayNameStore
import xin.shaohang.fastdrop.data.HistoryDirection
import xin.shaohang.fastdrop.data.HistoryRecord
import xin.shaohang.fastdrop.data.HistoryStatus
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.OutgoingFiles
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.data.ReceivedFileStore
import xin.shaohang.fastdrop.net.BleNearby
import xin.shaohang.fastdrop.net.DirectLinkController
import xin.shaohang.fastdrop.net.DirectLinkFactory
import xin.shaohang.fastdrop.net.HostAddressFinder
import xin.shaohang.fastdrop.net.NearbyDevice
import xin.shaohang.fastdrop.net.NearbySource
import xin.shaohang.fastdrop.net.NsdNearby
import xin.shaohang.fastdrop.net.RadioHelper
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
    private val displayNameStore = DisplayNameStore(app)
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val nsdNearby = NsdNearby(app)
    private val wifiDirectNearby = WifiDirectNearby(app)
    private val bleNearby = BleNearby(app)

    private val _ui = MutableStateFlow(
        SessionUiState(
            vpnActive = VpnDetector.isVpnActive(app),
            displayName = displayNameStore.current(),
            wifiEnabled = RadioHelper.isWifiEnabled(app),
            bluetoothEnabled = RadioHelper.isBluetoothEnabled(app),
        ),
    )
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
    private var lastPeerName: String? = null
    private var discoveryStartedAt = 0L

    fun history(): List<HistoryRecord> = historyStore.list()

    fun displayName(): String = displayNameStore.current()

    fun saveDisplayName(raw: String): String {
        val saved = displayNameStore.save(raw)
        _ui.update { it.copy(displayName = saved) }
        // Refresh BLE presence advertise if we are discovering / idle home.
        if (_ui.value.phase == TransferPhase.SCANNING) {
            startBlePresence()
        }
        return saved
    }

    fun refreshVpn() {
        _ui.update {
            it.copy(
                vpnActive = VpnDetector.isVpnActive(app),
                wifiEnabled = RadioHelper.isWifiEnabled(app),
                bluetoothEnabled = RadioHelper.isBluetoothEnabled(app),
            )
        }
    }

    /**
     * Called after returning from the system Wi-Fi panel or Bluetooth enable dialog.
     * Continues a pending send/receive when radios are now available.
     */
    fun onRadioSettingsReturned() {
        refreshVpn()
        val pending = _ui.value.pendingRadioAction
        if (pending == PendingRadioAction.NONE) return
        val wifiOn = RadioHelper.isWifiEnabled(app)
        val btOn = RadioHelper.isBluetoothEnabled(app)
        when (pending) {
            PendingRadioAction.CONTINUE_SEND -> {
                if (!wifiOn) {
                    _ui.update {
                        it.copy(
                            needsWifiPanel = true,
                            radioHint = WIFI_PANEL_HINT,
                            wifiEnabled = false,
                        )
                    }
                    return
                }
                _ui.update {
                    it.copy(
                        needsWifiPanel = false,
                        radioHint = null,
                        pendingRadioAction = PendingRadioAction.NONE,
                        wifiEnabled = true,
                    )
                }
                if (_ui.value.phase == TransferPhase.PERMISSIONS && _ui.value.role == TransferRole.SEND) {
                    // Stay on permissions; user still taps grant if needed.
                } else if (_ui.value.phase == TransferPhase.PICKING_FILES) {
                    // Picker already launched / will launch.
                } else if (pendingPicked.isNotEmpty() &&
                    _ui.value.role == TransferRole.SEND &&
                    _ui.value.phase in setOf(TransferPhase.PREPARING_LINK, TransferPhase.FAILED, TransferPhase.PERMISSIONS)
                ) {
                    machine.dispatch(TransferEvent.RESET)
                    machine.dispatch(TransferEvent.START_SEND)
                    machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
                    machine.dispatch(TransferEvent.FILES_PICKED)
                    _ui.update {
                        it.copy(
                            phase = TransferPhase.PREPARING_LINK,
                            pickedFiles = pendingPicked,
                            statusText = if (forceHotspot) "正在准备临时 Wi-Fi 通道…" else "正在准备连接（优先同一局域网）…",
                            errorText = null,
                            keepScreenOn = true,
                        )
                    }
                    startForeground()
                    val generation = linkGeneration.incrementAndGet()
                    worker = scope.launch {
                        runSend(pendingPicked, preferLan = !forceHotspot, generation = generation)
                    }
                }
            }
            PendingRadioAction.CONTINUE_RECEIVE -> {
                if (!wifiOn) {
                    _ui.update {
                        it.copy(
                            needsWifiPanel = true,
                            radioHint = WIFI_PANEL_HINT,
                            wifiEnabled = false,
                        )
                    }
                    return
                }
                val stillNeedBt = RadioHelper.hasBluetoothLe(app) && !btOn
                _ui.update {
                    it.copy(
                        needsWifiPanel = false,
                        needsBluetoothEnable = stillNeedBt,
                        radioHint = if (stillNeedBt) BT_ENABLE_HINT else null,
                        pendingRadioAction = if (stillNeedBt) {
                            PendingRadioAction.CONTINUE_RECEIVE
                        } else {
                            PendingRadioAction.NONE
                        },
                        wifiEnabled = true,
                        bluetoothEnabled = btOn,
                    )
                }
                if (!stillNeedBt && _ui.value.phase == TransferPhase.SCANNING) {
                    startNearbyDiscovery()
                } else if (!stillNeedBt &&
                    _ui.value.phase == TransferPhase.PERMISSIONS &&
                    _ui.value.role == TransferRole.RECEIVE
                ) {
                    // User continues with grant.
                }
            }
            PendingRadioAction.NONE -> Unit
        }
    }

    fun openHistory() {
        stopNearbyDiscovery()
        _ui.update {
            it.copy(
                screen = AppScreen.HISTORY,
                nearbyDevices = emptyList(),
                displayName = displayNameStore.current(),
            )
        }
    }

    fun backHome() {
        if (_ui.value.phase !in TERMINAL_OR_IDLE) {
            cancel()
        }
        stopNearbyDiscovery()
        cleanupNow()
        forceHotspot = false
        lastPeerName = null
        machine.dispatch(TransferEvent.RESET)
        _ui.value = homeState()
    }

    fun beginSend() {
        cancelled.set(false)
        forceHotspot = false
        lastPeerName = null
        stopNearbyDiscovery()
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_SEND)
        val wifi = prepareWifiForTransfer(PendingRadioAction.CONTINUE_SEND)
        _ui.value = SessionUiState(
            screen = AppScreen.SESSION,
            phase = TransferPhase.PERMISSIONS,
            role = TransferRole.SEND,
            statusText = "请授予权限后选择文件",
            vpnActive = VpnDetector.isVpnActive(app),
            keepScreenOn = true,
            displayName = displayNameStore.current(),
            wifiEnabled = RadioHelper.isWifiEnabled(app),
            bluetoothEnabled = RadioHelper.isBluetoothEnabled(app),
            needsWifiPanel = wifi.needsPanel,
            radioHint = wifi.hint,
            pendingRadioAction = wifi.pending,
        )
    }

    fun beginReceive() {
        cancelled.set(false)
        forceHotspot = false
        lastPeerName = null
        machine.dispatch(TransferEvent.RESET)
        machine.dispatch(TransferEvent.START_RECEIVE)
        val wifi = prepareWifiForTransfer(PendingRadioAction.CONTINUE_RECEIVE)
        val bt = prepareBluetoothForDiscovery(wifi.pending)
        _ui.value = SessionUiState(
            screen = AppScreen.SESSION,
            phase = TransferPhase.PERMISSIONS,
            role = TransferRole.RECEIVE,
            statusText = "请授予权限后选择附近设备或扫描二维码",
            vpnActive = VpnDetector.isVpnActive(app),
            keepScreenOn = true,
            displayName = displayNameStore.current(),
            wifiEnabled = RadioHelper.isWifiEnabled(app),
            bluetoothEnabled = RadioHelper.isBluetoothEnabled(app),
            needsWifiPanel = wifi.needsPanel,
            needsBluetoothEnable = bt.needsEnable,
            radioHint = wifi.hint ?: bt.hint,
            pendingRadioAction = when {
                wifi.needsPanel -> PendingRadioAction.CONTINUE_RECEIVE
                bt.needsEnable -> PendingRadioAction.CONTINUE_RECEIVE
                else -> PendingRadioAction.NONE
            },
        )
    }

    fun onPermissionsResult(granted: Boolean, denied: List<String> = emptyList()) {
        if (!granted) {
            machine.dispatch(TransferEvent.PERMISSIONS_DENIED)
            val hint = xin.shaohang.fastdrop.permission.AppPermissions.denialMessage(denied)
            _ui.update {
                it.copy(
                    phase = TransferPhase.PERMISSIONS,
                    statusText = "需要权限才能继续",
                    permissionDenied = true,
                    permissionDeniedHint = hint,
                    errorText = hint,
                    keepScreenOn = true,
                )
            }
            return
        }
        machine.dispatch(TransferEvent.PERMISSIONS_GRANTED)
        _ui.update {
            it.copy(permissionDenied = false, permissionDeniedHint = null, errorText = null)
        }
        val role = machine.state.role
        if (role == TransferRole.SEND) {
            val wifi = prepareWifiForTransfer(PendingRadioAction.CONTINUE_SEND)
            if (wifi.needsPanel) {
                _ui.update {
                    it.copy(
                        phase = TransferPhase.PERMISSIONS,
                        statusText = "请先打开 Wi-Fi",
                        needsWifiPanel = true,
                        radioHint = wifi.hint,
                        pendingRadioAction = PendingRadioAction.CONTINUE_SEND,
                        errorText = null,
                    )
                }
                return
            }
            _ui.update {
                it.copy(
                    phase = TransferPhase.PICKING_FILES,
                    statusText = "请选择要发送的文件",
                    errorText = null,
                    needsWifiPanel = false,
                    radioHint = null,
                    pendingRadioAction = PendingRadioAction.NONE,
                )
            }
        } else {
            val wifi = prepareWifiForTransfer(PendingRadioAction.CONTINUE_RECEIVE)
            val bt = prepareBluetoothForDiscovery(PendingRadioAction.CONTINUE_RECEIVE)
            if (wifi.needsPanel || bt.needsEnable) {
                _ui.update {
                    it.copy(
                        phase = TransferPhase.PERMISSIONS,
                        statusText = "请先打开 Wi-Fi / 蓝牙后再继续",
                        needsWifiPanel = wifi.needsPanel,
                        needsBluetoothEnable = bt.needsEnable,
                        radioHint = wifi.hint ?: bt.hint,
                        pendingRadioAction = PendingRadioAction.CONTINUE_RECEIVE,
                        errorText = null,
                    )
                }
                return
            }
            _ui.update {
                it.copy(
                    phase = TransferPhase.SCANNING,
                    statusText = "可点选附近设备，或扫描对方二维码",
                    errorText = null,
                    needsWifiPanel = false,
                    needsBluetoothEnable = false,
                    radioHint = null,
                    pendingRadioAction = PendingRadioAction.NONE,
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
        val wifi = prepareWifiForTransfer(PendingRadioAction.CONTINUE_SEND)
        if (wifi.needsPanel) {
            machine.dispatch(TransferEvent.FILES_PICKED)
            _ui.update {
                it.copy(
                    phase = TransferPhase.PERMISSIONS,
                    pickedFiles = picked,
                    statusText = "请先打开 Wi-Fi 再继续发送",
                    needsWifiPanel = true,
                    radioHint = wifi.hint,
                    pendingRadioAction = PendingRadioAction.CONTINUE_SEND,
                    role = TransferRole.SEND,
                )
            }
            return
        }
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
                displayName = displayNameStore.current(),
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
        connectWithPayload(payload, fromNearby = false, peerName = null)
    }

    fun onNearbySelected(device: NearbyDevice) {
        if (_ui.value.phase != TransferPhase.SCANNING) return
        when (device.source) {
            NearbySource.LAN_NSD -> {
                val payload = device.payload
                if (payload == null) {
                    _ui.update { it.copy(errorText = "该局域网设备尚未提供连接信息，请稍候或改用扫码") }
                    return
                }
                connectWithPayload(payload, fromNearby = true, peerName = device.displayName)
            }
            NearbySource.BLUETOOTH_LE -> {
                val address = device.bleAddress
                if (address.isNullOrBlank()) {
                    _ui.update { it.copy(errorText = "无法识别该蓝牙设备，请改用扫码") }
                    return
                }
                if (!device.hasSession) {
                    _ui.update {
                        it.copy(
                            errorText = "「${device.displayName}」已在附近，但尚未开始发送。请让对方点「发送文件」并出现等待页后再点选，或改用扫码。",
                        )
                    }
                    return
                }
                _ui.update {
                    it.copy(
                        phase = TransferPhase.CONNECTING,
                        statusText = "正在通过蓝牙获取「${device.displayName}」的连接信息…",
                        errorText = null,
                        peerDisplayName = device.displayName,
                        nearbyDevices = emptyList(),
                    )
                }
                stopNearbyDiscovery(keepBleAdvertise = false)
                worker = scope.launch {
                    try {
                        val payload = withContext(Dispatchers.IO) {
                            bleNearby.fetchPayload(address)
                        }
                        connectWithPayload(payload, fromNearby = true, peerName = device.displayName)
                    } catch (e: Exception) {
                        val msg = e.message?.takeIf { it.any { ch -> ch.code > 127 } }
                            ?: "无法通过蓝牙获取连接信息，请靠近对方后重试，或改用扫码"
                        _ui.update {
                            it.copy(
                                phase = TransferPhase.SCANNING,
                                statusText = "可点选附近设备，或扫描对方二维码",
                                errorText = msg,
                                keepScreenOn = true,
                            )
                        }
                        startNearbyDiscovery()
                    }
                }
            }
            NearbySource.WIFI_DIRECT -> {
                _ui.update {
                    it.copy(
                        errorText = "已发现 Wi-Fi Direct 设备「${device.displayName}」，但系统无法在未配对时自动交换连接信息。请改用蓝牙附近列表（双方均开蓝牙），或扫描发送方二维码。",
                    )
                }
            }
        }
    }

    private fun connectWithPayload(payload: QrPayload, fromNearby: Boolean, peerName: String?) {
        stopNearbyDiscovery()
        machine.dispatch(TransferEvent.QR_SCANNED)
        sessionToken = payload.token
        currentPayload = payload
        lastPeerName = peerName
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
                peerDisplayName = peerName,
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
                pendingRadioAction = PendingRadioAction.NONE,
                needsWifiPanel = false,
                needsBluetoothEnable = false,
            )
        }
        cleanupAsync()
    }

    private data class WifiPrep(
        val needsPanel: Boolean,
        val hint: String?,
        val pending: PendingRadioAction,
    )

    private data class BtPrep(
        val needsEnable: Boolean,
        val hint: String?,
    )

    private fun prepareWifiForTransfer(pending: PendingRadioAction): WifiPrep {
        if (RadioHelper.isWifiEnabled(app)) {
            return WifiPrep(false, null, PendingRadioAction.NONE)
        }
        return when (RadioHelper.tryEnableWifi(app)) {
            RadioHelper.WifiEnableResult.ALREADY_ON,
            RadioHelper.WifiEnableResult.ENABLED,
            -> WifiPrep(false, null, PendingRadioAction.NONE)
            RadioHelper.WifiEnableResult.NEEDS_USER_PANEL,
            RadioHelper.WifiEnableResult.UNAVAILABLE,
            -> WifiPrep(true, WIFI_PANEL_HINT, pending)
        }
    }

    private fun prepareBluetoothForDiscovery(@Suppress("UNUSED_PARAMETER") pendingIfNeeded: PendingRadioAction): BtPrep {
        if (!RadioHelper.hasBluetoothLe(app)) {
            return BtPrep(false, null)
        }
        if (RadioHelper.isBluetoothEnabled(app)) {
            return BtPrep(false, null)
        }
        return BtPrep(true, BT_ENABLE_HINT)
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

            val myName = displayNameStore.current()
            if (transport == LinkTransport.LAN) {
                nsdNearby.advertise(payload, myName) { msg ->
                    _ui.update { state ->
                        if (state.errorText == null) state.copy(errorText = msg) else state
                    }
                }
            }
            // Always BLE-advertise the live session so cross-network peers can tap without QR.
            bleNearby.startSessionAdvertise(myName, payload) { msg ->
                _ui.update { state ->
                    if (state.errorText == null) state.copy(errorText = msg) else state
                }
            }

            val status = when (transport) {
                LinkTransport.LAN -> "同一局域网已就绪，等待对方点选本机或扫码…"
                LinkTransport.HOTSPOT -> "临时 Wi-Fi 已就绪。对方可在蓝牙附近列表点选本机（无需扫码），也可扫码连接…"
                LinkTransport.WIFI_DIRECT -> "Wi-Fi Direct 已就绪。对方可在蓝牙附近列表点选本机（无需扫码），也可扫码连接…"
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
                    displayName = myName,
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
                bleNearby.stopAdvertise()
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
                                    peerName = lastPeerName,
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
                "无法连上发送方 ${payload.hostIpv4}:${payload.port}。请确认双方已连同一 Wi-Fi，关闭 VPN 后重试；若不在同一网络，请让发送方点「改用临时 Wi-Fi」后再扫码或点选蓝牙附近设备"
            else ->
                "已加入临时网络但无法连上发送方。请靠近对方、关闭 VPN 后重试，或重新扫码 / 点选蓝牙附近设备"
        }
        throw IllegalStateException(hint, last)
    }

    private fun startNearbyDiscovery() {
        discoveryStartedAt = System.currentTimeMillis()
        val merged = linkedMapOf<String, NearbyDevice>()
        fun publish() {
            val elapsed = System.currentTimeMillis() - discoveryStartedAt
            val list = merged.values.toList()
            _ui.update { state ->
                val hint = when {
                    list.isNotEmpty() -> null
                    elapsed > 12_000L && !RadioHelper.isBluetoothEnabled(app) ->
                        "未发现设备。请打开蓝牙与 Wi-Fi，并确认对方已打开本应用。"
                    elapsed > 15_000L ->
                        "暂未发现附近设备。同一局域网靠 NSD；跨网络请双方打开蓝牙。仍可扫码。"
                    else -> state.radioHint
                }
                state.copy(nearbyDevices = list, radioHint = hint ?: state.radioHint)
            }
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
        if (RadioHelper.isBluetoothEnabled(app) && RadioHelper.hasBluetoothLe(app)) {
            startBlePresence()
            bleNearby.startScan { devices ->
                merged.entries.removeIf { it.value.source == NearbySource.BLUETOOTH_LE }
                devices.forEach { merged[it.id] = it }
                publish()
            }
        } else if (RadioHelper.hasBluetoothLe(app)) {
            _ui.update {
                it.copy(
                    needsBluetoothEnable = true,
                    radioHint = BT_ENABLE_HINT,
                    pendingRadioAction = PendingRadioAction.CONTINUE_RECEIVE,
                )
            }
        }
    }

    private fun startBlePresence() {
        bleNearby.startPresenceAdvertise(displayNameStore.current()) { msg ->
            _ui.update { state ->
                if (state.errorText == null) state.copy(errorText = msg) else state
            }
        }
    }

    private fun stopNearbyDiscovery(keepBleAdvertise: Boolean = false) {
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
        try {
            bleNearby.stopScan()
        } catch (_: Exception) {
        }
        if (!keepBleAdvertise) {
            try {
                bleNearby.stopAdvertise()
            } catch (_: Exception) {
            }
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
            return raw
        }
        return when {
            payload?.transport == LinkTransport.LAN ->
                raw ?: "局域网连接失败。请确认双方在同一 Wi-Fi；否则请让发送方改用临时 Wi-Fi 后再扫码或点选蓝牙附近设备"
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
                    peerName = lastPeerName,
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
                        peerName = lastPeerName,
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
            bleNearby.stopAdvertise()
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

    private fun homeState(): SessionUiState = SessionUiState(
        vpnActive = VpnDetector.isVpnActive(app),
        displayName = displayNameStore.current(),
        wifiEnabled = RadioHelper.isWifiEnabled(app),
        bluetoothEnabled = RadioHelper.isBluetoothEnabled(app),
    )

    companion object {
        private const val WIFI_PANEL_HINT =
            "Android 10 及以上系统不允许应用自行打开 Wi-Fi。请点下方按钮，在系统面板中打开 Wi-Fi 后返回，传输会自动继续。无需连接任何路由器。"
        private const val BT_ENABLE_HINT =
            "附近蓝牙发现需要打开蓝牙。应用不会静默开关蓝牙，请点下方按钮允许开启。"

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
