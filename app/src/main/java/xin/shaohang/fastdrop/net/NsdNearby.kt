package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import xin.shaohang.fastdrop.core.QrPayload
import java.net.Inet4Address
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * LAN discovery via NSD/mDNS (`_fastdrop._tcp`).
 * Resolves are serialized: Android often returns FAILURE_ALREADY_ACTIVE when
 * several services appear at once.
 */
class NsdNearby(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val handler = Handler(Looper.getMainLooper())
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val found = ConcurrentHashMap<String, NearbyDevice>()
    private val queuedKeys = ConcurrentHashMap.newKeySet<String>()
    private val resolveQueue = ArrayDeque<PendingResolve>()
    private var resolveInFlight = false
    private var devicesCallback: ((List<NearbyDevice>) -> Unit)? = null
    private var discovering = false

    fun advertise(payload: QrPayload, displayName: String, onError: (String) -> Unit = {}) {
        stopAdvertising()
        val name = displayName.trim().ifBlank { "面对面快传" }.take(40)
        val info = NsdServiceInfo().apply {
            serviceName = "FD-$name".take(56)
            serviceType = SERVICE_TYPE
            port = payload.port
            setAttribute(ATTR_PAYLOAD, payload.encodeNearby())
            setAttribute(ATTR_NAME, name)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                onError("局域网广播失败（$errorCode）")
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
        }
        registrationListener = listener
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            onError(e.message ?: "无法广播本机服务")
        }
    }

    fun stopAdvertising() {
        val listener = registrationListener ?: return
        registrationListener = null
        try {
            nsd.unregisterService(listener)
        } catch (_: Exception) {
        }
    }

    fun startDiscovery(onDevices: (List<NearbyDevice>) -> Unit) {
        stopDiscovery()
        discovering = true
        devicesCallback = onDevices
        found.clear()
        queuedKeys.clear()
        resolveQueue.clear()
        resolveInFlight = false
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                onDevices(emptyList())
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!discovering) return
                if (!serviceInfo.serviceType.contains("fastdrop", ignoreCase = true) &&
                    serviceInfo.serviceType != SERVICE_TYPE
                ) {
                    return
                }
                enqueueResolve(serviceInfo, attempt = 0)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName.removePrefix("FD-")
                found.entries.removeIf {
                    it.value.displayName == name || it.value.displayName == serviceInfo.serviceName
                }
                publish()
            }
        }
        discoveryListener = listener
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            onDevices(emptyList())
        }
    }

    private data class PendingResolve(
        val info: NsdServiceInfo,
        val key: String,
        val attempt: Int,
    )

    private fun enqueueResolve(serviceInfo: NsdServiceInfo, attempt: Int) {
        val key = "${serviceInfo.serviceName}|${serviceInfo.serviceType}"
        if (attempt == 0 && !queuedKeys.add(key)) return
        resolveQueue.addLast(PendingResolve(serviceInfo, key, attempt))
        pumpResolve()
    }

    private fun pumpResolve() {
        if (!discovering || resolveInFlight) return
        val next = resolveQueue.pollFirst() ?: return
        resolveInFlight = true
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(
                next.info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                        handler.post {
                            resolveInFlight = false
                            if (!discovering) return@post
                            if (next.attempt < MAX_RESOLVE_ATTEMPTS) {
                                handler.postDelayed({
                                    enqueueResolve(next.info, next.attempt + 1)
                                }, 280L * (next.attempt + 1))
                            } else {
                                queuedKeys.remove(next.key)
                            }
                            pumpResolve()
                        }
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        handler.post {
                            resolveInFlight = false
                            queuedKeys.remove(next.key)
                            if (discovering) {
                                handleResolved(resolved)
                            }
                            pumpResolve()
                        }
                    }
                },
            )
        } catch (_: Exception) {
            resolveInFlight = false
            if (next.attempt < MAX_RESOLVE_ATTEMPTS) {
                handler.postDelayed({
                    enqueueResolve(next.info, next.attempt + 1)
                }, 280L * (next.attempt + 1))
            } else {
                queuedKeys.remove(next.key)
            }
            pumpResolve()
        }
    }

    private fun handleResolved(resolved: NsdServiceInfo) {
        val attrs = resolved.attributes
        val payloadRaw = attrs[ATTR_PAYLOAD]?.toString(Charsets.UTF_8)
            ?: attrs[ATTR_PAYLOAD]?.let { String(it) }
        val payload = payloadRaw?.let { QrPayload.tryDecode(it) } ?: return
        val name = attrs[ATTR_NAME]?.toString(Charsets.UTF_8)
            ?: resolved.serviceName.removePrefix("FD-").ifBlank { "附近设备" }
        val resolvedHost = (resolved.host as? Inet4Address)?.hostAddress
        val host = resolvedHost ?: payload.hostIpv4
        val device = NearbyDevice(
            id = "nsd:${host}:${payload.port}:${payload.tokenHex().take(8)}",
            displayName = name,
            source = NearbySource.LAN_NSD,
            payload = payload.copy(hostIpv4 = host),
        )
        found[device.id] = device
        publish()
    }

    private fun publish() {
        devicesCallback?.invoke(found.values.sortedBy { it.displayName })
    }

    fun stopDiscovery() {
        discovering = false
        devicesCallback = null
        queuedKeys.clear()
        resolveQueue.clear()
        resolveInFlight = false
        handler.removeCallbacksAndMessages(null)
        val listener = discoveryListener ?: return
        discoveryListener = null
        try {
            nsd.stopServiceDiscovery(listener)
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        stopDiscovery()
        stopAdvertising()
    }

    companion object {
        const val SERVICE_TYPE = "_fastdrop._tcp."
        private const val ATTR_PAYLOAD = "p"
        private const val ATTR_NAME = "n"
        private const val MAX_RESOLVE_ATTEMPTS = 4
    }
}

private fun ByteArray.toString(charset: java.nio.charset.Charset): String = String(this, charset)
