package xin.shaohang.fastdrop.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import xin.shaohang.fastdrop.core.Bytes
import xin.shaohang.fastdrop.core.LinkTransport
import xin.shaohang.fastdrop.core.QrPayload
import xin.shaohang.fastdrop.core.WifiSecurity

class GattChunkTest {
    @Test
    fun reassemblesChunksWhenMtuIsSmall() {
        val payload = QrPayload(
            ssid = "AndroidShare_4821",
            passphrase = "p@ss-临时",
            hostIpv4 = "192.168.43.1",
            port = 41234,
            token = Bytes.fromHex("00112233445566778899aabbccddeeff"),
            security = WifiSecurity.WPA2,
            transport = LinkTransport.HOTSPOT,
        ).encode()
        assertTruePayloadLongerThanLegacyAtt(payload)

        val blob = GattChunk.encodeBlob(payload, "欢快的狐狸-42")
        val chunks = mutableListOf<ByteArray>()
        var offset = 0
        val mtuPayload = 20
        while (offset < blob.size) {
            val chunk = GattChunk.slice(blob, offset, mtuPayload)
            chunks += chunk
            offset += chunk.size
        }
        val assembled = GattChunk.assemble(chunks, blob.size)
        assertArrayEquals(blob, assembled)
        val decoded = GattChunk.decodeBlob(assembled)
        assertEquals(payload, decoded.payload)
        assertEquals("欢快的狐狸-42", decoded.displayName)
        assertEquals(payload, QrPayload.decode(decoded.payload).encode())
    }

    @Test
    fun lengthAndOffsetRoundTrip() {
        assertEquals(300, GattChunk.parseLengthPrefix(GattChunk.lengthPrefix(300)))
        assertEquals(42, GattChunk.parseOffset(GattChunk.offsetBytes(42)))
    }

    private fun assertTruePayloadLongerThanLegacyAtt(payload: String) {
        org.junit.Assert.assertTrue(
            "encoded QrPayload must exceed legacy 20-byte ATT value, was ${payload.length}",
            payload.toByteArray(Charsets.UTF_8).size > 20,
        )
    }
}
