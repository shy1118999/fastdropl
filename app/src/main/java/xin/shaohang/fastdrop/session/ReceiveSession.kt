package xin.shaohang.fastdrop.session

import android.Manifest
import android.content.Context
import android.os.Build
import javax.net.SocketFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xin.shaohang.fastdrop.core.FileSink
import xin.shaohang.fastdrop.core.Invite
import xin.shaohang.fastdrop.core.Link
import xin.shaohang.fastdrop.core.Offer
import xin.shaohang.fastdrop.core.PeerCancelledException
import xin.shaohang.fastdrop.core.Progress
import xin.shaohang.fastdrop.core.ProgressThrottle
import xin.shaohang.fastdrop.core.Transfer
import xin.shaohang.fastdrop.core.unreceivedLabel
import xin.shaohang.fastdrop.data.Direction
import xin.shaohang.fastdrop.data.DownloadSink
import xin.shaohang.fastdrop.data.HistoryRecord
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.Outcome
import xin.shaohang.fastdrop.data.ReceivedFile
import xin.shaohang.fastdrop.net.BleClient
import xin.shaohang.fastdrop.net.BleException
import xin.shaohang.fastdrop.net.BleSender
import xin.shaohang.fastdrop.net.Connector
import xin.shaohang.fastdrop.net.JoinException
import xin.shaohang.fastdrop.net.LanSender
import xin.shaohang.fastdrop.net.LocalNetworks
import xin.shaohang.fastdrop.net.Radios
import xin.shaohang.fastdrop.net.WifiJoin
import xin.shaohang.fastdrop.net.blockingIo
import xin.shaohang.fastdrop.net.browseBle
import xin.shaohang.fastdrop.net.browseLan

/** A sender in the nearby list, merged from mDNS and BLE by session id. */
data class Sender(val sessionId: Int, val name: String, val lanInvite: Invite?, val bleAddress: String?)

sealed interface ReceiveState {
    data class Searching(val senders: List<Sender> = emptyList(), val notice: String? = null) : ReceiveState
    data class Connecting(val message: String) : ReceiveState
    data object NeedWifi : ReceiveState
    data object NeedLocation : ReceiveState
    data class Receiving(val peer: String, val progress: Progress) : ReceiveState
    data class Done(val peer: String, val files: List<ReceivedFile>) : ReceiveState
    data class Failed(val message: String) : ReceiveState
}

class ReceiveSession(
    private val context: Context,
    private val name: String,
    private val history: HistoryStore,
) : Session {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow<ReceiveState>(ReceiveState.Searching())
    val state: StateFlow<ReceiveState> = mutableState

    override val status = state.map {
        when (it) {
            is ReceiveState.Connecting, ReceiveState.NeedWifi, ReceiveState.NeedLocation -> "正在连接对方"
            is ReceiveState.Receiving -> "正在接收 ${(it.progress.fraction * 100).toInt()}%"
            else -> null
        }
    }.distinctUntilChanged()

    override val transferring get() = state.value is ReceiveState.Receiving

    private val ble = BleClient(context)
    private var discovery: Job? = null
    private val found = MutableStateFlow(emptyList<Sender>())

    override fun start() {
        discovery = scope.launch {
            var lan = emptyList<LanSender>()
            var nearby = emptyList<BleSender>()
            fun publish() {
                found.value = merge(lan, nearby)
                val current = mutableState.value
                if (current is ReceiveState.Searching) mutableState.value = current.copy(senders = found.value)
            }
            launch {
                browseLan(context).collect {
                    lan = it
                    publish()
                }
            }
            var scanning: Job? = null
            while (true) {
                val on = Radios.isBluetoothOn(context)
                if (on && scanning == null) {
                    scanning = launch {
                        browseBle(context).collect {
                            nearby = it
                            publish()
                        }
                    }
                } else if (!on && scanning != null) {
                    scanning.cancel()
                    scanning = null
                    nearby = emptyList()
                    publish()
                }
                delay(1_000)
            }
        }
    }

    fun scanned(text: String) {
        val current = mutableState.value as? ReceiveState.Searching ?: return
        val invite = Invite.decode(text)
        if (invite == null) {
            mutableState.value = current.copy(notice = "这不是「递一下」发送页上的二维码")
            return
        }
        val known = found.value.firstOrNull { it.sessionId == invite.sessionId }
        connect(invite, known?.bleAddress, scanned = true)
    }

    fun select(sender: Sender) {
        if (mutableState.value !is ReceiveState.Searching) return
        connect(sender.lanInvite, sender.bleAddress, scanned = false)
    }

    override fun close() {
        scope.cancel()
    }

    private fun merge(lan: List<LanSender>, nearby: List<BleSender>): List<Sender> {
        val merged = LinkedHashMap<Int, Sender>()
        lan.forEach {
            merged[it.invite.sessionId] = Sender(it.invite.sessionId, it.name, it.invite, null)
        }
        nearby.forEach {
            merged[it.sessionId] = merged[it.sessionId]?.copy(bleAddress = it.address)
                ?: Sender(it.sessionId, it.name, null, it.address)
        }
        return merged.values.sortedBy { it.name }
    }

    private fun connect(known: Invite?, bleAddress: String?, scanned: Boolean) {
        mutableState.value = ReceiveState.Connecting("正在连接…")
        // A code is often scanned before Bluetooth has found its sender, so keep looking then.
        if (bleAddress != null) discovery?.cancel()
        scope.launch {
            val wifi = WifiJoin(context)
            try {
                var invite = known ?: run {
                    mutableState.value = ReceiveState.Connecting("正在通过蓝牙获取连接信息…")
                    ble.readInvite(checkNotNull(bleAddress))
                }
                val waiting = if (scanned) "正在连接…" else "请让对方点「允许」…"
                var opened = open(invite, invite.hosts, LocalNetworks.factories(context), 2_500, waiting)
                if (opened == null) {
                    if (invite.hotspot == null) {
                        val address = bleAddress ?: findOverBluetooth(invite.sessionId)
                        discovery?.cancel()
                        if (address != null) invite = askForHotspot(invite, address)
                    }
                    val hotspot = invite.hotspot ?: throw SessionException(
                        "连不上对方。请让两台手机连同一个 Wi-Fi，或让对方点「开启热点」后重新扫码",
                    )
                    awaitWifi()
                    awaitLocation()
                    mutableState.value = ReceiveState.Connecting("请在系统弹窗中点「连接」…")
                    val joined = wifi.join(hotspot)
                    mutableState.value = ReceiveState.Connecting("正在连接…")
                    var attempt = 0
                    while (opened == null && attempt++ < 4) {
                        if (attempt > 1) delay(800)
                        opened = open(invite, invite.hosts + joined.gateways, listOf(joined.factory), 4_000, waiting)
                    }
                }
                val connection = opened ?: throw SessionException("已连上对方热点，但无法建立传输连接，请重试")
                discovery?.cancel()
                receive(connection.first, connection.second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val shown = if (e is BleException || e is JoinException) SessionException(e.message!!) else e
                mutableState.value = ReceiveState.Failed(describeFailure(shown, LocalNetworks.isVpnActive(context)))
            } finally {
                discovery?.cancel()
                wifi.close()
            }
        }
    }

    /** Connects to the first reachable host that completes the handshake. */
    private suspend fun open(
        invite: Invite,
        hosts: List<String>,
        factories: List<SocketFactory>,
        timeoutMs: Int,
        waitingMessage: String,
    ): Pair<Link, Offer>? = Connector.connect(hosts, invite.port, factories, timeoutMs) { socket ->
        val link = Link(socket)
        mutableState.value = ReceiveState.Connecting(waitingMessage)
        link to blockingIo(link) { Transfer.greet(link, invite.token, name) }
    }

    private suspend fun findOverBluetooth(sessionId: Int): String? {
        if (!Radios.isBluetoothOn(context)) return null
        mutableState.value = ReceiveState.Connecting("正在通过蓝牙寻找对方…")
        return withTimeoutOrNull(8_000) {
            found.mapNotNull { senders -> senders.firstOrNull { it.sessionId == sessionId }?.bleAddress }.first()
        }
    }

    private suspend fun askForHotspot(invite: Invite, address: String): Invite {
        mutableState.value = ReceiveState.Connecting("不在同一网络，正在请对方开启热点…")
        var latest = ble.readInvite(address)
        if (latest.hotspot == null) {
            ble.requestHotspot(address)
            withTimeoutOrNull(30_000) {
                while (latest.hotspot == null) {
                    delay(1_500)
                    latest = ble.readInvite(address)
                }
            }
        }
        if (latest.sessionId != invite.sessionId) throw SessionException("对方已重新开始发送，请重新扫码")
        if (latest.hotspot == null) throw SessionException("对方没能开启热点，请让对方查看发送页上的提示")
        // Keep our token: a scanned one still skips approval.
        return latest.copy(token = invite.token)
    }

    private suspend fun awaitWifi() {
        if (Radios.isWifiOn(context)) return
        mutableState.value = ReceiveState.NeedWifi
        while (!Radios.isWifiOn(context)) delay(500)
    }

    /** Android 8.1 and 9 hide the network name without location, so a join could never be confirmed. */
    private suspend fun awaitLocation() {
        if (Build.VERSION.SDK_INT !in Build.VERSION_CODES.O_MR1..Build.VERSION_CODES.P) return
        if (!Radios.granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            throw SessionException("连接对方热点需要定位权限，请在系统设置里允许后重试")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !Radios.locationSwitchMissing(context)) return
        mutableState.value = ReceiveState.NeedLocation
        while (Radios.locationSwitchMissing(context)) delay(500)
    }

    private suspend fun receive(link: Link, offer: Offer) {
        val peer = offer.senderName.take(40).ifBlank { "对方" }
        val sink = DownloadSink(context)
        // Remembered so that a broken-off receive can name the file it was on.
        var announced = 0
        var current: String? = null
        val tracked = FileSink { name, mime ->
            announced++
            current = name
            sink.create(name, mime)
        }
        var outcome = Outcome.SUCCESS
        mutableState.value = ReceiveState.Receiving(peer, Progress(0, offer.count, "", 0, offer.totalBytes))
        val throttle = ProgressThrottle { mutableState.value = ReceiveState.Receiving(peer, it) }
        try {
            blockingIo(link) { cancelled ->
                link.timeout(30_000)
                Transfer.receive(link, offer, tracked, cancelled, throttle::offer)
            }
            mutableState.value = ReceiveState.Done(peer, sink.saved.toList())
        } catch (e: CancellationException) {
            outcome = Outcome.CANCELLED
            throw e
        } catch (e: PeerCancelledException) {
            outcome = Outcome.CANCELLED
            throw e
        } catch (e: Exception) {
            outcome = Outcome.FAILED
            throw e
        } finally {
            link.close()
            // Verified files stay on disk even if a later one failed.
            val saved = sink.saved.map {
                HistoryRecord(
                    fileName = it.name,
                    sizeBytes = it.size,
                    direction = Direction.RECEIVED,
                    status = Outcome.SUCCESS,
                    uri = it.uri?.toString(),
                    mimeType = it.mime,
                    peerName = peer,
                    text = it.text,
                )
            }
            val remaining = offer.count - saved.size
            val missed = if (outcome == Outcome.SUCCESS || remaining <= 0) {
                null
            } else {
                HistoryRecord(
                    fileName = unreceivedLabel(current.takeIf { announced > saved.size }, remaining),
                    sizeBytes = (offer.totalBytes - saved.sumOf { it.sizeBytes }).coerceAtLeast(0),
                    direction = Direction.RECEIVED,
                    status = outcome,
                    uri = null,
                    mimeType = null,
                    peerName = peer,
                )
            }
            history.add(listOfNotNull(missed) + saved)
        }
    }
}
