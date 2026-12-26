package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import xin.shaohang.fastdrop.core.QrPayload
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * BLE advertising + GATT session exchange for nearby discovery without QR.
 *
 * Advertise carries a short name + "has session" flag. The full [QrPayload]
 * is served from a GATT characteristic so receivers can auto-connect after tap.
 */
class BleNearby(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var gattServer: BluetoothGattServer? = null

    @Volatile
    private var sessionPayload: String? = null

    @Volatile
    private var advertiseName: String = "面对面快传"

    private val found = ConcurrentHashMap<String, NearbyDevice>()

    @SuppressLint("MissingPermission")
    fun startSessionAdvertise(displayName: String, payload: QrPayload, onError: (String) -> Unit = {}) {
        sessionPayload = payload.encode()
        startAdvertiseInternal(displayName, hasSession = true, onError)
    }

    @SuppressLint("MissingPermission")
    fun startPresenceAdvertise(displayName: String, onError: (String) -> Unit = {}) {
        sessionPayload = null
        startAdvertiseInternal(displayName, hasSession = false, onError)
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertiseInternal(
        displayName: String,
        hasSession: Boolean,
        onError: (String) -> Unit,
    ) {
        stopAdvertise()
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            onError("蓝牙未开启，无法广播本机")
            return
        }
        if (!RadioHelper.hasBluetoothLe(appContext)) {
            onError("本机不支持低功耗蓝牙广播")
            return
        }
        advertiseName = displayName.take(18)
        ensureGattServer(onError)
        val adv = bt.bluetoothLeAdvertiser
        if (adv == null) {
            onError("当前无法启动蓝牙广播（可能被系统限制）")
            return
        }
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()
        val flag = if (hasSession) FLAG_HAS_SESSION else FLAG_PRESENCE
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addServiceData(ParcelUuid(SERVICE_UUID), byteArrayOf(flag))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(
                ParcelUuid(NAME_UUID),
                advertiseName.toByteArray(Charsets.UTF_8).take(20).toByteArray(),
            )
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) = Unit
            override fun onStartFailure(errorCode: Int) {
                onError("蓝牙广播失败（$errorCode）")
            }
        }
        advertiseCallback = cb
        try {
            try {
                @Suppress("DEPRECATION")
                bt.name = "FD-${advertiseName.take(11)}"
            } catch (_: Exception) {
            }
            adv.startAdvertising(settings, data, scanResponse, cb)
        } catch (_: SecurityException) {
            onError("缺少蓝牙广播权限")
        } catch (e: Exception) {
            onError(e.message ?: "无法启动蓝牙广播")
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureGattServer(onError: (String) -> Unit) {
        if (gattServer != null) return
        val mgr = bluetoothManager ?: return
        try {
            gattServer = mgr.openGattServer(
                appContext,
                object : BluetoothGattServerCallback() {
                    override fun onCharacteristicReadRequest(
                        device: BluetoothDevice?,
                        requestId: Int,
                        offset: Int,
                        characteristic: BluetoothGattCharacteristic?,
                    ) {
                        val server = gattServer ?: return
                        if (device == null || characteristic == null) return
                        val value = when (characteristic.uuid) {
                            CHAR_PAYLOAD_UUID -> (sessionPayload ?: "").toByteArray(Charsets.UTF_8)
                            CHAR_NAME_UUID -> advertiseName.toByteArray(Charsets.UTF_8)
                            else -> ByteArray(0)
                        }
                        val slice = if (offset >= value.size) {
                            ByteArray(0)
                        } else {
                            value.copyOfRange(offset, value.size)
                        }
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_SUCCESS,
                            offset,
                            slice,
                        )
                    }
                },
            )
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    CHAR_PAYLOAD_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    CHAR_NAME_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ,
                ),
            )
            gattServer?.addService(service)
        } catch (_: SecurityException) {
            onError("缺少蓝牙连接权限，无法提供会话信息")
        } catch (e: Exception) {
            onError(e.message ?: "无法启动蓝牙服务")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopAdvertise() {
        val adv = advertiser
        val cb = advertiseCallback
        if (adv != null && cb != null) {
            try {
                adv.stopAdvertising(cb)
            } catch (_: Exception) {
            }
        }
        advertiser = null
        advertiseCallback = null
        try {
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
    }

    @SuppressLint("MissingPermission")
    fun startScan(onDevices: (List<NearbyDevice>) -> Unit) {
        stopScan()
        found.clear()
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            onDevices(emptyList())
            return
        }
        val leScanner = bt.bluetoothLeScanner
        if (leScanner == null) {
            onDevices(emptyList())
            return
        }
        scanner = leScanner
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                if (result == null) return
                handleScanResult(result, onDevices)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                results?.forEach { handleScanResult(it, onDevices) }
            }

            override fun onScanFailed(errorCode: Int) {
                onDevices(found.values.sortedBy { it.displayName })
            }
        }
        scanCallback = cb
        try {
            leScanner.startScan(listOf(filter), settings, cb)
        } catch (_: SecurityException) {
            onDevices(emptyList())
        } catch (_: Exception) {
            onDevices(emptyList())
        }
    }

    private fun handleScanResult(result: ScanResult, onDevices: (List<NearbyDevice>) -> Unit) {
        val device = result.device ?: return
        val address = device.address ?: return
        val record = result.scanRecord
        val serviceData = record?.getServiceData(ParcelUuid(SERVICE_UUID))
        val hasSession = serviceData?.firstOrNull()?.toInt() == FLAG_HAS_SESSION.toInt()
        val nameBytes = record?.getServiceData(ParcelUuid(NAME_UUID))
        val name = when {
            nameBytes != null && nameBytes.isNotEmpty() ->
                String(nameBytes, Charsets.UTF_8).trim().ifBlank { fallbackName(device) }
            !record?.deviceName.isNullOrBlank() -> record?.deviceName!!.removePrefix("FD-")
            else -> fallbackName(device)
        }
        val nearby = NearbyDevice(
            id = "ble:$address",
            displayName = name,
            source = NearbySource.BLUETOOTH_LE,
            payload = null,
            bleAddress = address,
            hasSession = hasSession,
        )
        found[nearby.id] = nearby
        handler.post {
            onDevices(
                found.values
                    .sortedWith(compareByDescending<NearbyDevice> { it.hasSession }.thenBy { it.displayName }),
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun fallbackName(device: BluetoothDevice): String {
        return try {
            device.name?.removePrefix("FD-")?.ifBlank { null }
        } catch (_: Exception) {
            null
        } ?: "蓝牙设备"
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val sc = scanner
        val cb = scanCallback
        if (sc != null && cb != null) {
            try {
                sc.stopScan(cb)
            } catch (_: Exception) {
            }
        }
        scanner = null
        scanCallback = null
    }

    /**
     * Connect GATT and read the session payload characteristic.
     * Throws when the peer is only advertising presence (not sending yet).
     */
    @SuppressLint("MissingPermission")
    fun fetchPayload(bleAddress: String, timeoutMs: Long = 12_000L): QrPayload {
        val bt = adapter ?: throw IllegalStateException("蓝牙不可用")
        if (!bt.isEnabled) throw IllegalStateException("请先打开蓝牙")
        val device = try {
            bt.getRemoteDevice(bleAddress)
        } catch (_: Exception) {
            throw IllegalStateException("无效的蓝牙设备地址")
        }
        val latch = CountDownLatch(1)
        val payloadRef = AtomicReference<String?>(null)
        val errorRef = AtomicReference<String?>(null)
        val gattRef = AtomicReference<BluetoothGatt?>(null)
        val finished = AtomicBoolean(false)

        fun finish() {
            if (finished.compareAndSet(false, true)) {
                latch.countDown()
            }
        }

        fun handleRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray?,
            status: Int,
        ) {
            if (characteristic.uuid != CHAR_PAYLOAD_UUID) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                errorRef.set("读取连接信息失败（$status）")
            } else {
                payloadRef.set(value?.toString(Charsets.UTF_8)?.trim().orEmpty())
            }
            try {
                gatt.disconnect()
            } catch (_: Exception) {
            }
            finish()
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    errorRef.set("蓝牙连接失败（$status）")
                    finish()
                    return
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        // Prefer larger MTU so a full QrPayload fits in one read.
                        if (!gatt.requestMtu(517)) {
                            gatt.discoverServices()
                        }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (payloadRef.get() == null && errorRef.get() == null) {
                            errorRef.set("蓝牙连接已断开")
                        }
                        finish()
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    errorRef.set("无法发现对方蓝牙服务")
                    finish()
                    return
                }
                val characteristic = gatt.getService(SERVICE_UUID)
                    ?.getCharacteristic(CHAR_PAYLOAD_UUID)
                if (characteristic == null) {
                    errorRef.set("对方未提供可连接会话，请让对方先点「发送文件」并等待")
                    finish()
                    return
                }
                if (!gatt.readCharacteristic(characteristic)) {
                    errorRef.set("读取连接信息失败")
                    finish()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                @Suppress("DEPRECATION")
                handleRead(gatt, characteristic, characteristic.value, status)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                handleRead(gatt, characteristic, value, status)
            }
        }

        val gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(appContext, false, callback)
        }
        gattRef.set(gatt)
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            try {
                gatt?.disconnect()
                gatt?.close()
            } catch (_: Exception) {
            }
            throw IllegalStateException("通过蓝牙获取连接信息超时，请靠近对方后重试，或改用扫码")
        }
        try {
            gattRef.get()?.close()
        } catch (_: Exception) {
        }
        errorRef.get()?.let { throw IllegalStateException(it) }
        val raw = payloadRef.get().orEmpty()
        if (raw.isBlank()) {
            throw IllegalStateException("对方尚未开始发送。请让对方点「发送文件」并出现等待页后再选")
        }
        return QrPayload.tryDecode(raw)
            ?: throw IllegalStateException("蓝牙会话信息无效，请让对方刷新发送页或改用扫码")
    }

    fun shutdown() {
        stopScan()
        stopAdvertise()
        found.clear()
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40001")
        val NAME_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40002")
        val CHAR_PAYLOAD_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40003")
        val CHAR_NAME_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40004")

        private const val FLAG_PRESENCE: Byte = 0
        private const val FLAG_HAS_SESSION: Byte = 1
    }
}
