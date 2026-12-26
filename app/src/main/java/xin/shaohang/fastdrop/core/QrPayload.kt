package xin.shaohang.fastdrop.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.util.Base64

enum class WifiSecurity(val code: Int) {
    OPEN(0),
    WPA2(1),
    WPA3(2),
    ;

    companion object {
        fun fromCode(code: Int): WifiSecurity =
            entries.firstOrNull { it.code == code } ?: WPA2
    }
}

data class QrPayload(
    val ssid: String,
    val passphrase: String,
    val hostIpv4: String,
    val port: Int,
    val token: ByteArray,
    val security: WifiSecurity = WifiSecurity.WPA2,
    val transport: LinkTransport = LinkTransport.HOTSPOT,
) {
    init {
        require(port in 1..65535) { "invalid port" }
        require(token.size == TOKEN_BYTES) { "token must be $TOKEN_BYTES bytes" }
        require(isIpv4(hostIpv4)) { "invalid ipv4" }
        if (transport.needsWifiJoin()) {
            require(ssid.isNotBlank()) { "ssid empty" }
        }
    }

    fun tokenHex(): String = Bytes.toHex(token)

    fun encode(): String {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { dos ->
            dos.writeByte(MAGIC_0)
            dos.writeByte(MAGIC_1)
            dos.writeByte(VERSION)
            dos.writeByte(transport.code)
            dos.writeByte(security.code)
            writeUtf8(dos, ssid)
            writeUtf8(dos, passphrase)
            val ip = InetAddress.getByName(hostIpv4).address
            require(ip.size == 4) { "ipv4 required" }
            dos.write(ip)
            dos.writeShort(port)
            dos.write(token)
        }
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        return PREFIX + encoded
    }

    /** Compact payload used in NSD TXT / nearby lists. */
    fun encodeNearby(): String = encode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrPayload) return false
        return ssid == other.ssid &&
            passphrase == other.passphrase &&
            hostIpv4 == other.hostIpv4 &&
            port == other.port &&
            security == other.security &&
            transport == other.transport &&
            token.contentEquals(other.token)
    }

    override fun hashCode(): Int {
        var result = ssid.hashCode()
        result = 31 * result + passphrase.hashCode()
        result = 31 * result + hostIpv4.hashCode()
        result = 31 * result + port
        result = 31 * result + security.hashCode()
        result = 31 * result + transport.hashCode()
        result = 31 * result + token.contentHashCode()
        return result
    }

    companion object {
        const val PREFIX = "FD1."
        /** v2 adds an explicit [LinkTransport] byte after version. */
        const val VERSION = 2
        const val VERSION_LEGACY = 1
        const val TOKEN_BYTES = 16
        private const val MAGIC_0 = 'F'.code
        private const val MAGIC_1 = 'D'.code

        fun randomToken(): ByteArray = Bytes.randomBytes(TOKEN_BYTES)

        fun decode(raw: String): QrPayload {
            val text = raw.trim()
            require(text.startsWith(PREFIX)) { "bad prefix" }
            val bytes = try {
                Base64.getUrlDecoder().decode(text.removePrefix(PREFIX))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("bad qr encoding", e)
            }
            DataInputStream(ByteArrayInputStream(bytes)).use { dis ->
                val m0 = dis.readUnsignedByte()
                val m1 = dis.readUnsignedByte()
                require(m0 == MAGIC_0 && m1 == MAGIC_1) { "bad magic" }
                val version = dis.readUnsignedByte()
                val transport: LinkTransport
                val security: WifiSecurity
                when (version) {
                    VERSION -> {
                        transport = LinkTransport.fromCode(dis.readUnsignedByte())
                        security = WifiSecurity.fromCode(dis.readUnsignedByte())
                    }
                    VERSION_LEGACY -> {
                        // Legacy payloads had no transport byte; treat as hotspot/direct join.
                        transport = LinkTransport.HOTSPOT
                        security = WifiSecurity.fromCode(dis.readUnsignedByte())
                    }
                    else -> throw IllegalArgumentException("unsupported version")
                }
                val ssid = readUtf8(dis)
                val passphrase = readUtf8(dis)
                val ipBytes = ByteArray(4)
                dis.readFully(ipBytes)
                val host = InetAddress.getByAddress(ipBytes).hostAddress
                    ?: throw IllegalArgumentException("bad ip")
                val port = dis.readUnsignedShort()
                val token = ByteArray(TOKEN_BYTES)
                dis.readFully(token)
                return QrPayload(
                    ssid = ssid,
                    passphrase = passphrase,
                    hostIpv4 = host,
                    port = port,
                    token = token,
                    security = security,
                    transport = transport,
                )
            }
        }

        fun tryDecode(raw: String): QrPayload? = try {
            decode(raw)
        } catch (_: Exception) {
            null
        }

        fun stripQuotes(value: String): String {
            val trimmed = value.trim()
            return if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
        }

        /**
         * SoftAp / WifiSsid.toString() on some OEMs yields `WifiSsid:xx…` hex.
         * Prefer UTF-8 bytes when available; fall back to quoted / plain forms.
         */
        fun normalizeSsid(raw: String?, utf8Bytes: ByteArray? = null): String {
            if (utf8Bytes != null && utf8Bytes.isNotEmpty()) {
                val fromBytes = String(utf8Bytes, Charsets.UTF_8).trim()
                if (fromBytes.isNotBlank() && fromBytes.none { it.code < 32 }) {
                    return stripQuotes(fromBytes)
                }
            }
            val text = stripQuotes(raw.orEmpty())
            if (text.startsWith("WifiSsid:", ignoreCase = true)) {
                val hex = text.substringAfter(':').trim()
                if (hex.length >= 2 && hex.length % 2 == 0) {
                    return try {
                        String(Bytes.fromHex(hex), Charsets.UTF_8)
                    } catch (_: Exception) {
                        text
                    }
                }
            }
            return text
        }

        private fun writeUtf8(dos: DataOutputStream, value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            require(bytes.size <= 255) { "field too long" }
            dos.writeByte(bytes.size)
            dos.write(bytes)
        }

        private fun readUtf8(dis: DataInputStream): String {
            val len = dis.readUnsignedByte()
            val bytes = ByteArray(len)
            dis.readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }

        private fun isIpv4(value: String): Boolean {
            val parts = value.split('.')
            if (parts.size != 4) return false
            return parts.all { part ->
                val n = part.toIntOrNull() ?: return false
                n in 0..255 && part == n.toString()
            }
        }
    }
}
