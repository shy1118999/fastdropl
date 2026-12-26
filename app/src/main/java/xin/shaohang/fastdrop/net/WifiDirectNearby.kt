package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper

/**
 * Lists nearby Wi-Fi Direct peers. Full file transfer still needs a QR/NSD
 * payload for port+token; this list helps the user see phones that also have
 * Wi-Fi Direct on and can fall back to scanning.
 */
class WifiDirectNearby(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var onPeers: ((List<NearbyDevice>) -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun start(onPeers: (List<NearbyDevice>) -> Unit) {
        stop()
        this.onPeers = onPeers
        val mgr = manager ?: run {
            onPeers(emptyList())
            return
        }
        channel = mgr.initialize(appContext, Looper.getMainLooper(), null)
        val ch = channel ?: run {
            onPeers(emptyList())
            return
        }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers(mgr, ch)
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_DISABLED,
                        )
                        if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                            onPeers(emptyList())
                        }
                    }
                }
            }
        }
        receiver = rx
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(rx, filter)
        }
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = Unit
            override fun onFailure(reason: Int) {
                onPeers(emptyList())
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        mgr.requestPeers(ch) { list ->
            val devices = list.deviceList
                .filter { it.status != WifiP2pDevice.UNAVAILABLE }
                .map { device ->
                    NearbyDevice(
                        id = "p2p:${device.deviceAddress}",
                        displayName = device.deviceName?.ifBlank { "Wi-Fi Direct 设备" } ?: "Wi-Fi Direct 设备",
                        source = NearbySource.WIFI_DIRECT,
                        payload = null,
                        wifiDirectAddress = device.deviceAddress,
                    )
                }
                .sortedBy { it.displayName }
            onPeers?.invoke(devices)
        }
    }

    fun stop() {
        val rx = receiver
        receiver = null
        if (rx != null) {
            try {
                appContext.unregisterReceiver(rx)
            } catch (_: Exception) {
            }
        }
        val mgr = manager
        val ch = channel
        if (mgr != null && ch != null) {
            try {
                mgr.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit
                    override fun onFailure(reason: Int) = Unit
                })
            } catch (_: Exception) {
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                try {
                    ch.close()
                } catch (_: Exception) {
                }
            }
        }
        channel = null
        onPeers = null
    }
}
