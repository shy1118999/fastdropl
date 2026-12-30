package xin.shaohang.fastdrop.session

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import xin.shaohang.fastdrop.core.HotspotInfo
import xin.shaohang.fastdrop.core.Invite
import xin.shaohang.fastdrop.core.Link
import xin.shaohang.fastdrop.core.PeerCancelledException
import xin.shaohang.fastdrop.core.Progress
import xin.shaohang.fastdrop.core.ProgressThrottle
import xin.shaohang.fastdrop.core.SharedText
import xin.shaohang.fastdrop.core.Transfer
import xin.shaohang.fastdrop.data.Direction
import xin.shaohang.fastdrop.data.HistoryRecord
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.Outcome
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.net.BleHost
import xin.shaohang.fastdrop.net.Hotspot
import xin.shaohang.fastdrop.net.HotspotException
import xin.shaohang.fastdrop.net.LocalNetworks
import xin.shaohang.fastdrop.net.NsdAdvertiser
import xin.shaohang.fastdrop.net.Radios
import xin.shaohang.fastdrop.net.blockingIo
import java.io.IOException
import java.net.ServerSocket

sealed interface HotspotState {
    data object Starting : HotspotState
    data object On : HotspotState

    /** Not running; [problem] is set when starting it failed. */
    data class Off(val problem: String? = null) : HotspotState
}

sealed interface SendState {
    data object Preparing : SendState

    data class Waiting(
        val code: String,
        val onLan: Boolean,
        val hotspot: HotspotState,
        /** Someone who picked us from their list and needs approval. */
        val requester: String? = null,
    ) : SendState

    data class Sending(val peer: String, val progress: Progress) : SendState
    data class Done(val peer: String) : SendState
    data class Failed(val message: String) : SendState
}

/**
 * Offers every way of reaching this phone at once and serves the first receiver.
 * Nothing here switches paths on a timer, so the QR code stays valid.
 */
class SendSession(
    private val context: Context,
    val files: List<PickedFile>,
    private val name: String,
    private val history: HistoryStore,
) : Session {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow<SendState>(SendState.Preparing)
    val state: StateFlow<SendState> = mutableState

    override val status = state.map {
        when (it) {
            SendState.Preparing, is SendState.Waiting -> "等待对方连接"
            is SendState.Sending -> "正在发送 ${(it.progress.fraction * 100).toInt()}%"
            else -> null
        }
    }.distinctUntilChanged()

    override val transferring get() = state.value is SendState.Sending

    private val sessionId = Invite.newSessionId()

    /** Shown only on screen, so presenting it proves the receiver is next to us. */
    private val scanToken = Invite.newToken()

    /** Readable by anyone nearby, so it always needs approval. */
    private val nearbyToken = Invite.newToken()

    @Volatile private var port = 0
    @Volatile private var hotspotInfo: HotspotInfo? = null

    private val hotspot = Hotspot(context, onLost = ::hotspotLost)
    private var hotspotState: HotspotState = HotspotState.Off()
    private var hotspotJob: Job? = null
    private val nsd = NsdAdvertiser(context)
    private var advertisedHosts: List<String>? = null
    private val ble = BleHost(
        context,
        invite = { invite(nearbyToken).encode().toByteArray() },
        onHotspotRequest = ::enableHotspot,
    )
    private var requester: String? = null
    private var decision: CompletableDeferred<Boolean>? = null
    private var announcing = false

    override fun start() {
        scope.launch { run() }
    }

    fun answer(accept: Boolean) {
        decision?.complete(accept)
    }

    fun enableHotspot() {
        if (!announcing || hotspotJob?.isActive == true || hotspotInfo != null) return
        hotspotState = HotspotState.Starting
        announce()
        hotspotJob = scope.launch {
            hotspotState = try {
                hotspotInfo = hotspot.start()
                HotspotState.On
            } catch (e: HotspotException) {
                HotspotState.Off(e.message)
            }
            announce()
        }
    }

    override fun close() {
        scope.cancel()
    }

    private fun hotspotLost() {
        hotspotInfo = null
        hotspotState = HotspotState.Off("系统关闭了热点")
        announce()
    }

    private suspend fun run() {
        var server: ServerSocket? = null
        try {
            val listening = ServerSocket(0)
            server = listening
            port = listening.localPort
            announcing = true
            val onWifi = LocalNetworks.wifiNetworks(context).isNotEmpty()
            announce()
            // Without concurrency support a hotspot would drop the Wi-Fi both phones
            // may be sharing, so it waits until the receiver or the user asks.
            if (!onWifi || Radios.supportsHotspotAlongsideWifi(context)) enableHotspot()
            val watcher = scope.launch {
                while (true) {
                    delay(2_000)
                    announce() // Picks up Wi-Fi changes and Bluetooth being switched on.
                }
            }
            try {
                serve(listening)
            } finally {
                watcher.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.value = SendState.Failed(describeFailure(e, LocalNetworks.isVpnActive(context)))
        } finally {
            stopAnnouncing()
            hotspotJob?.cancel()
            hotspot.close()
            runCatching { server?.close() }
        }
    }

    private fun invite(token: ByteArray) =
        Invite(sessionId, token, port, LocalNetworks.ipv4Addresses(), hotspotInfo)

    private fun announce() {
        if (!announcing) return
        val current = invite(scanToken)
        mutableState.value = SendState.Waiting(
            code = current.encode(),
            onLan = current.hosts.isNotEmpty(),
            hotspot = hotspotState,
            requester = requester,
        )
        if (current.hosts != advertisedHosts) {
            advertisedHosts = current.hosts
            // mDNS is visible to the whole network, so it never carries hotspot credentials.
            if (current.hosts.isEmpty()) nsd.close() else nsd.start(name, current.copy(nearbyToken, hotspot = null))
        }
        ble.start(sessionId, name)
    }

    private fun stopAnnouncing() {
        announcing = false
        advertisedHosts = null
        nsd.close()
        ble.close()
    }

    private suspend fun serve(server: ServerSocket) {
        while (true) {
            val link = Link(blockingIo(server) { server.accept() })
            try {
                val hello = blockingIo(link) {
                    link.timeout(5_000)
                    Transfer.readHello(link)
                }
                val scanned = Transfer.tokenMatches(scanToken, hello.token)
                if (!scanned && !Transfer.tokenMatches(nearbyToken, hello.token)) {
                    blockingIo(link) { Transfer.reject(link, "二维码已失效，请重新扫描") }
                    continue
                }
                val peer = hello.name.take(40).ifBlank { "对方" }
                blockingIo(link) { Transfer.acknowledge(link) }
                if (!scanned && !askUser(link, peer)) {
                    blockingIo(link) { Transfer.reject(link, "对方没有同意接收请求") }
                    continue
                }
                stopAnnouncing()
                transfer(link, peer)
                return
            } catch (e: IOException) {
                // A stray or abandoned connection must not end the session.
                if (!announcing) throw e
            } finally {
                link.close()
            }
        }
    }

    /** Throws if the requester leaves first, so that the next connection gets served. */
    private suspend fun askUser(link: Link, peer: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        decision = answer
        requester = peer
        announce()
        try {
            val deadline = SystemClock.elapsedRealtime() + 45_000
            while (SystemClock.elapsedRealtime() < deadline) {
                // It sends nothing while waiting, so a closed stream means it gave up.
                if (blockingIo(link) { link.peerClosed(300) }) throw IOException("对方已离开")
                if (answer.isCompleted) return answer.await()
            }
            return false
        } finally {
            decision = null
            requester = null
            announce()
        }
    }

    private suspend fun transfer(link: Link, peer: String) {
        val outgoing = files.map { it.toOutgoing(context.contentResolver) }
        val total = files.sumOf { it.size.coerceAtLeast(0) }
        mutableState.value = SendState.Sending(peer, Progress(0, files.size, files.first().name, 0, total))
        val throttle = ProgressThrottle { mutableState.value = SendState.Sending(peer, it) }
        try {
            blockingIo(link) { cancelled ->
                link.timeout(60_000)
                Transfer.send(link, name, outgoing, cancelled, throttle::offer)
            }
        } catch (e: CancellationException) {
            record(peer, Outcome.CANCELLED)
            throw e
        } catch (e: PeerCancelledException) {
            record(peer, Outcome.CANCELLED)
            throw e
        } catch (e: Exception) {
            record(peer, Outcome.FAILED)
            throw e
        }
        record(peer, Outcome.SUCCESS)
        mutableState.value = SendState.Done(peer)
    }

    private fun record(peer: String, outcome: Outcome) {
        history.add(
            files.map {
                HistoryRecord(
                    fileName = it.name,
                    sizeBytes = it.size.coerceAtLeast(0),
                    direction = Direction.SENT,
                    status = outcome,
                    uri = it.uri?.toString(),
                    mimeType = it.mime,
                    peerName = peer,
                    text = it.text?.takeIf(SharedText::fits),
                )
            },
        )
    }
}
