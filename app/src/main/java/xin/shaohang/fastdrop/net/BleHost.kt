package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import xin.shaohang.fastdrop.core.BleBeacon
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object BleIds {
    val SERVICE: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40010")
    val INVITE: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40011")
    val HOTSPOT_REQUEST: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40012")
}

/**
 * Sender side: advertises the session and serves the current invite over GATT.
 * [invite] is read on every new request so it can change while advertising.
 */
class BleHost(
    private val context: Context,
    private val invite: () -> ByteArray,
    private val onHotspotRequest: () -> Unit,
) : Closeable {
    private var server: BluetoothGattServer? = null
    private var advertising: AdvertiseCallback? = null
    private val main = Handler(Looper.getMainLooper())

    /** Value being read by each device, frozen so a long read stays consistent. */
    private val snapshots = ConcurrentHashMap<String, ByteArray>()

    private val isRunning: Boolean get() = server != null

    @SuppressLint("MissingPermission")
    fun start(sessionId: Int, name: String) {
        if (!Radios.hasBluetoothLe(context) || !Radios.isBluetoothOn(context)) {
            close() // A server opened before Bluetooth was switched off is dead.
            return
        }
        if (isRunning) return
        runCatching {
            val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val gatt = manager.openGattServer(context, callback(sessionId, name)) ?: return
            server = gatt
            val service = BluetoothGattService(BleIds.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    BleIds.INVITE,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    BleIds.HOTSPOT_REQUEST,
                    BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE,
                ),
            )
            gatt.addService(service)
        }.onFailure { close() }
    }

    /** Advertising starts only once the service exists, so early readers do not miss it. */
    @SuppressLint("MissingPermission")
    private fun advertise(sessionId: Int, name: String) {
        if (server == null || advertising != null) return
        val advertiser = Radios.bluetoothAdapter(context)?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // 31 bytes per packet: the UUID fills the first, id + name go in the scan response.
        val data = AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(BleIds.SERVICE))
            .build()
        val response = AdvertiseData.Builder()
            .addManufacturerData(BleBeacon.COMPANY_ID, BleBeacon.encode(sessionId, name))
            .build()
        val listener = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                main.post { close() } // The next start() call tries again.
            }
        }
        runCatching {
            advertiser.startAdvertising(settings, data, response, listener)
            advertising = listener
        }
    }

    private fun callback(sessionId: Int, name: String) = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status == BluetoothGatt.GATT_SUCCESS) main.post { advertise(sessionId, name) }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (offset == 0) snapshots[device.address] = invite()
            val value = snapshots[device.address]
            val valid = characteristic.uuid == BleIds.INVITE && value != null && offset <= value.size
            server?.sendResponse(
                device,
                requestId,
                if (valid) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                offset,
                if (valid) value!!.copyOfRange(offset, value.size) else null,
            )
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            if (characteristic.uuid == BleIds.HOTSPOT_REQUEST) main.post(onHotspotRequest)
            if (responseNeeded) {
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun close() {
        advertising?.let { listener ->
            runCatching { Radios.bluetoothAdapter(context)?.bluetoothLeAdvertiser?.stopAdvertising(listener) }
        }
        advertising = null
        runCatching { server?.close() }
        server = null
        snapshots.clear()
    }
}
