package xin.shaohang.fastdrop.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.security.SecureRandom
import java.util.Base64

enum class WifiSecurity { OPEN, WPA2, WPA3 }

data class HotspotInfo(val ssid: String, val passphrase: String, val security: WifiSecurity)

/**
 * Everything a receiver needs to reach a sender. The same structure travels over
 * QR, NSD and BLE; only [token] differs (see [newToken]).
 */
class Invite(
    val sessionId: Int,
    val token: ByteArray,
    val port: Int,
    val hosts: List<String>,
    val hotspot: HotspotInfo? = null,
) {
    init {
        require(token.size == TOKEN_BYTES) { "bad token" }
        require(port in 1..65535) { "bad port" }
        require(hosts.size <= MAX_HOSTS) { "too many hosts" }
    }

    fun copy(
        token: ByteArray = this.token,
        port: Int = this.port,
        hosts: List<String> = this.hosts,
        hotspot: HotspotInfo? = this.hotspot,
    ) = Invite(sessionId, token, port, hosts, hotspot)

    fun encode(): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeByte(VERSION)
            writeInt(sessionId)
            write(token)
            writeShort(port)
            writeByte(hosts.size)
            hosts.forEach { write(ipv4Bytes(it)) }
            writeBoolean(hotspot != null)
            if (hotspot != null) {
                writeByte(hotspot.security.ordinal)
                writeUTF(hotspot.ssid)
                writeUTF(hotspot.passphrase)
            }
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
    }

    companion object {
        private const val PREFIX = "FD3."
        private const val VERSION = 3
        const val TOKEN_BYTES = 16
        const val MAX_HOSTS = 6

        fun newToken(): ByteArray = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }

        fun newSessionId(): Int = SecureRandom().nextInt()

        /** Returns null for anything that is not a well-formed invite. */
        fun decode(text: String): Invite? = runCatching {
            val trimmed = text.trim()
            require(trimmed.startsWith(PREFIX))
            val raw = Base64.getUrlDecoder().decode(trimmed.removePrefix(PREFIX))
            DataInputStream(ByteArrayInputStream(raw)).run {
                require(readUnsignedByte() == VERSION)
                val sessionId = readInt()
                val token = ByteArray(TOKEN_BYTES).also { readFully(it) }
                val port = readUnsignedShort()
                val hosts = List(readUnsignedByte()) {
                    val ip = ByteArray(4).also { readFully(it) }
                    InetAddress.getByAddress(ip).hostAddress!!
                }
                val hotspot = if (readBoolean()) {
                    val security = WifiSecurity.entries[readUnsignedByte()]
                    HotspotInfo(ssid = readUTF(), passphrase = readUTF(), security = security)
                } else {
                    null
                }
                require(available() == 0)
                Invite(sessionId, token, port, hosts, hotspot)
            }
        }.getOrNull()

        private fun ipv4Bytes(ip: String): ByteArray {
            val parts = ip.split('.').map { it.toInt() }
            require(parts.size == 4 && parts.all { it in 0..255 }) { "bad ipv4: $ip" }
            return ByteArray(4) { parts[it].toByte() }
        }
    }
}
