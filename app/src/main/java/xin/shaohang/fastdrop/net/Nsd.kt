package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xin.shaohang.fastdrop.core.Invite
import java.io.Closeable
import java.net.Inet4Address
import kotlin.coroutines.resume

private const val SERVICE_TYPE = "_fastdrop._tcp."
private const val ATTR_INVITE = "i"
private const val ATTR_NAME = "n"

private fun nsdManager(context: Context) =
    context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

/** Announces a sender on the local network. The invite must not contain hotspot credentials. */
class NsdAdvertiser(context: Context) : Closeable {
    private val manager = nsdManager(context)
    private var listener: NsdManager.RegistrationListener? = null

    fun start(name: String, invite: Invite) {
        close()
        val info = NsdServiceInfo().apply {
            serviceName = "FD-%08x".format(invite.sessionId)
            serviceType = SERVICE_TYPE
            port = invite.port
            setAttribute(ATTR_INVITE, invite.encode())
            setAttribute(ATTR_NAME, name)
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
            listener = registration
        }
    }

    override fun close() {
        listener?.let { runCatching { manager.unregisterService(it) } }
        listener = null
    }
}

class LanSender(val name: String, val invite: Invite)

/** Senders currently visible over mDNS. */
fun browseLan(context: Context): Flow<List<LanSender>> = callbackFlow {
    val manager = nsdManager(context)
    val found = mutableMapOf<String, LanSender>()
    // Android rejects concurrent resolves, so they are queued.
    val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val lost = Channel<String>(Channel.UNLIMITED)

    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            toResolve.trySend(info)
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            lost.trySend(info.serviceName)
        }

        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
    }
    val started = runCatching {
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }.isSuccess

    launch {
        for (info in toResolve) {
            var sender: LanSender? = null
            var attempt = 0
            while (sender == null && attempt++ < 3) {
                sender = withTimeoutOrNull(4_000) { resolve(manager, info) }
                if (sender == null) delay(300)
            }
            if (sender != null) {
                found[info.serviceName] = sender
                trySend(found.values.toList())
            }
        }
    }
    launch {
        for (name in lost) {
            if (found.remove(name) != null) trySend(found.values.toList())
        }
    }

    awaitClose {
        if (started) runCatching { manager.stopServiceDiscovery(listener) }
    }
}

@Suppress("DEPRECATION")
private suspend fun resolve(manager: NsdManager, info: NsdServiceInfo): LanSender? =
    suspendCancellableCoroutine { continuation ->
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                if (!continuation.isActive) return
                val attributes = resolved.attributes
                val invite = attributes[ATTR_INVITE]?.let { Invite.decode(String(it)) }
                if (invite == null) {
                    continuation.resume(null)
                    return
                }
                // The address mDNS reached us from is the one most likely to work.
                val seen = (resolved.host as? Inet4Address)?.hostAddress
                val hosts = (listOfNotNull(seen) + invite.hosts).distinct().take(Invite.MAX_HOSTS)
                val name = attributes[ATTR_NAME]?.let { String(it) } ?: "附近设备"
                continuation.resume(LanSender(name, invite.copy(hosts = hosts)))
            }
        }
        runCatching { manager.resolveService(info, listener) }
            .onFailure { continuation.resume(null) }
    }
