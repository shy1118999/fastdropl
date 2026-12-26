package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import xin.shaohang.fastdrop.core.QrPayload
import xin.shaohang.fastdrop.core.WifiSecurity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WifiDirectController(
    context: Context,
) : DirectLinkController {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        ?: throw IllegalStateException("本机不支持 Wi-Fi Direct")
    private val channel = manager.initialize(appContext, Looper.getMainLooper(), null)
        ?: throw IllegalStateException("无法初始化 Wi-Fi Direct")

    @SuppressLint("MissingPermission")
    override fun start(): DirectLinkInfo {
        // Clear a stale group so createGroup is more reliable across OEMs.
        removeGroupQuietly(timeoutMs = 4_000L)

        val latch = CountDownLatch(1)
        val error = AtomicReference<String?>(null)

        manager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                latch.countDown()
            }

            override fun onFailure(reason: Int) {
                error.set("创建 Wi-Fi Direct 群组失败（$reason）")
                latch.countDown()
            }
        })

        if (!latch.await(15, TimeUnit.SECONDS)) {
            throw IllegalStateException("创建 Wi-Fi Direct 超时")
        }
        error.get()?.let { throw IllegalStateException(it) }

        val group = awaitGroup()
        val ssid = QrPayload.stripQuotes(group.networkName.orEmpty())
        val pass = group.passphrase.orEmpty()
        if (ssid.isBlank()) throw IllegalStateException("Wi-Fi Direct 名称为空")
        val ip = HostAddressFinder.waitForHotspotIpv4(
            timeoutMs = 8_000L,
        ) ?: "192.168.49.1"
        return DirectLinkInfo(
            ssid = ssid,
            passphrase = pass,
            hostIpv4 = ip,
            security = if (pass.isBlank()) WifiSecurity.OPEN else WifiSecurity.WPA2,
            mode = LinkMode.WIFI_DIRECT,
        )
    }

    @SuppressLint("MissingPermission")
    override fun stop() {
        removeGroupQuietly(timeoutMs = 5_000L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                channel.close()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun awaitGroup(): WifiP2pGroup {
        var lastError: String? = null
        repeat(10) { attempt ->
            try {
                return requestGroupOnce()
            } catch (e: Exception) {
                lastError = e.message
                Thread.sleep(300L * (attempt + 1))
            }
        }
        throw IllegalStateException(lastError ?: "无法读取 Wi-Fi Direct 群组信息")
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupOnce(): WifiP2pGroup {
        val latch = CountDownLatch(1)
        val result = AtomicReference<WifiP2pGroup?>(null)
        val error = AtomicReference<String?>(null)
        manager.requestGroupInfo(channel) { group ->
            if (group == null) {
                error.set("无法读取 Wi-Fi Direct 群组信息")
            } else {
                result.set(group)
            }
            latch.countDown()
        }
        if (!latch.await(8, TimeUnit.SECONDS)) {
            throw IllegalStateException("读取 Wi-Fi Direct 信息超时")
        }
        error.get()?.let { throw IllegalStateException(it) }
        return result.get() ?: throw IllegalStateException("Wi-Fi Direct 群组为空")
    }

    @SuppressLint("MissingPermission")
    private fun removeGroupQuietly(timeoutMs: Long) {
        val latch = CountDownLatch(1)
        try {
            manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    latch.countDown()
                }

                override fun onFailure(reason: Int) {
                    latch.countDown()
                }
            })
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
        }
    }
}
