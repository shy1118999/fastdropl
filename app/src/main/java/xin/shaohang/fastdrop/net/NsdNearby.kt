package xin.shaohang.fastdrop.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import xin.shaohang.fastdrop.core.QrPayload
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LAN discovery via NSD/mDNS (`_fastdrop._tcp`).
 * TXT carries the same connect payload as the QR code so tapping a device
 * is equivalent to scanning.
 */
class NsdNearby(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val advertised = AtomicBoolean(false)
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolving = ConcurrentHashMap.newKeySet<String>()

    fun deviceDisplayName(): String {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
        } else {
            null
        }
        return name?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    fun advertise(payload: QrPayload, onError: (String) -> Unit = {}) {
        stopAdvertising()
        val info = NsdServiceInfo().apply {
            serviceName = "FD-${deviceDisplayName()}".take(56)
            serviceType = SERVICE_TYPE
            port = payload.port
            setAttribute(ATTR_PAYLOAD, payload.encodeNearby())
            setAttribute(ATTR_NAME, deviceDisplayName().take(40))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                advertised.set(false)
                onError("局域网广播失败（$errorCode）")
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {
                advertised.set(true)
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {
                advertised.set(false)
            }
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
        advertised.set(false)
    }

    fun startDiscovery(onDevices: (List<NearbyDevice>) -> Unit) {
        stopDiscovery()
        val found = ConcurrentHashMap<String, NearbyDevice>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                onDevices(emptyList())
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("fastdrop", ignoreCase = true) &&
                    serviceInfo.serviceType != SERVICE_TYPE
                ) {
                    return
                }
                val key = "${serviceInfo.serviceName}|${serviceInfo.serviceType}"
                if (!resolving.add(key)) return
                try {
                    nsd.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                                resolving.remove(key)
                            }

                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                resolving.remove(key)
                                val attrs = resolved.attributes
                                val payloadRaw = attrs[ATTR_PAYLOAD]?.toString(Charsets.UTF_8)
                                    ?: attrs[ATTR_PAYLOAD]?.let { String(it) }
                                val payload = payloadRaw?.let { QrPayload.tryDecode(it) }
                                if (payload == null) return
                                val name = attrs[ATTR_NAME]?.toString(Charsets.UTF_8)
                                    ?: resolved.serviceName
                                        .removePrefix("FD-")
                                        .ifBlank { "附近设备" }
                                val resolvedHost = (resolved.host as? Inet4Address)?.hostAddress
                                val host = resolvedHost ?: payload.hostIpv4
                                val device = NearbyDevice(
                                    id = "nsd:${host}:${payload.port}:${payload.tokenHex().take(8)}",
                                    displayName = name,
                                    source = NearbySource.LAN_NSD,
                                    payload = payload.copy(hostIpv4 = host),
                                )
                                found[device.id] = device
                                onDevices(found.values.sortedBy { it.displayName })
                            }
                        },
                    )
                } catch (_: Exception) {
                    resolving.remove(key)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val prefix = "FD-"
                val name = serviceInfo.serviceName.removePrefix(prefix)
                found.entries.removeIf { it.value.displayName == name || it.value.displayName == serviceInfo.serviceName }
                onDevices(found.values.sortedBy { it.displayName })
            }
        }
        discoveryListener = listener
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            onDevices(emptyList())
        }
    }

    fun stopDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        resolving.clear()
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
    }
}

private fun ByteArray.toString(charset: java.nio.charset.Charset): String = String(this, charset)
