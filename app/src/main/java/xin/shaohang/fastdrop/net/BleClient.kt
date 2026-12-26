package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import xin.shaohang.fastdrop.core.Invite

class BleException(message: String) : Exception(message)

/** Receiver side: one short GATT connection per operation. */
@SuppressLint("MissingPermission") // A refusal surfaces as SecurityException, handled in [retrying].
class BleClient(private val context: Context) {
    suspend fun readInvite(address: String): Invite = retrying {
        session(address) { gatt, events ->
            val characteristic = characteristic(gatt, BleIds.INVITE)
            check(gatt.readCharacteristic(characteristic))
            val value = events.await<Event.Read>().value
            Invite.decode(String(value)) ?: throw BleException("对方版本不兼容，请双方升级应用")
        }
    }

    @Suppress("DEPRECATION")
    suspend fun requestHotspot(address: String) = retrying {
        session(address) { gatt, events ->
            val characteristic = characteristic(gatt, BleIds.HOTSPOT_REQUEST)
            val value = byteArrayOf(1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            } else {
                characteristic.value = value
                check(gatt.writeCharacteristic(characteristic))
            }
            events.await<Event.Written>()
            Unit
        }
    }

    /** First connection attempts fail often on Android (status 133). */
    private suspend fun <T> retrying(block: suspend () -> T): T {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                return block()
            } catch (e: BleException) {
                last = e
            } catch (e: TimeoutCancellationException) {
                last = BleException("蓝牙连接超时，请靠近对方")
            } catch (e: CancellationException) {
                throw e // Also an IllegalStateException, so it must be caught first.
            } catch (e: IllegalStateException) {
                last = BleException("蓝牙读取失败")
            } catch (e: SecurityException) {
                throw BleException("缺少蓝牙权限，请改用扫码")
            }
            delay(400L * (attempt + 1))
        }
        throw last!!
    }

    private sealed interface Event {
        data object Connected : Event
        data object Discovered : Event
        class Mtu : Event
        class Read(val value: ByteArray) : Event
        data object Written : Event
        class Failed(val status: Int) : Event
    }

    private suspend inline fun <reified T : Event> Channel<Event>.await(): T {
        while (true) {
            when (val event = receive()) {
                is T -> return event
                is Event.Failed -> throw BleException("蓝牙连接失败（${event.status}）")
                else -> Unit
            }
        }
    }

    private fun characteristic(gatt: BluetoothGatt, id: java.util.UUID): BluetoothGattCharacteristic =
        gatt.getService(BleIds.SERVICE)?.getCharacteristic(id)
            ?: throw BleException("对方已停止发送")

    private suspend fun <T> session(
        address: String,
        block: suspend (BluetoothGatt, Channel<Event>) -> T,
    ): T {
        val adapter = Radios.bluetoothAdapter(context)?.takeIf { Radios.isBluetoothOn(context) }
            ?: throw BleException("请先打开蓝牙")
        val events = Channel<Event>(Channel.UNLIMITED)
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                events.trySend(
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        Event.Connected
                    } else {
                        Event.Failed(status)
                    },
                )
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                events.trySend(Event.Mtu())
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                events.trySend(if (status == BluetoothGatt.GATT_SUCCESS) Event.Discovered else Event.Failed(status))
            }

            @Deprecated("Deprecated in Java")
            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                read(characteristic.value ?: ByteArray(0), status)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                read(value, status)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                events.trySend(if (status == BluetoothGatt.GATT_SUCCESS) Event.Written else Event.Failed(status))
            }

            private fun read(value: ByteArray, status: Int) {
                events.trySend(if (status == BluetoothGatt.GATT_SUCCESS) Event.Read(value) else Event.Failed(status))
            }
        }

        var gatt: BluetoothGatt? = null
        try {
            return withTimeout(10_000) {
                val connection = adapter.getRemoteDevice(address)
                    .connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                    ?: throw BleException("无法连接对方蓝牙")
                gatt = connection
                events.await<Event.Connected>()
                if (connection.requestMtu(517)) events.await<Event.Mtu>()
                check(connection.discoverServices())
                events.await<Event.Discovered>()
                block(connection, events)
            }
        } finally {
            gatt?.let {
                runCatching { it.disconnect() }
                runCatching { it.close() }
            }
        }
    }
}
