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
import xin.shaohang.fastdrop.core.Utf8Clip
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * BLE advertising + chunked GATT session exchange.
 *
 * Scan response carries a UTF-8-safe short name. Full payload and full name
 * are always read through the chunk protocol so a 23-byte ATT MTU cannot
 * truncate the session.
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

    @Volatile
    private var sessionBlob: ByteArray = ByteArray(0)

    @Volatile
    private var chunkOffset: Int = 0

    @Volatile
    var onNeedHotspotFallback: (() -> Unit)? = null

    private val found = ConcurrentHashMap<String, NearbyDevice>()
    private val nameFetchInFlight = ConcurrentHashMap.newKeySet<String>()

    @SuppressLint("MissingPermission")
    fun startSessionAdvertise(displayName: String, payload: QrPayload, onError: (String) -> Unit = {}) {
        sessionPayload = payload.encode()
        rebuildBlob()
        startAdvertiseInternal(displayName, hasSession = true, onError)
    }

    @SuppressLint("MissingPermission")
    fun startPresenceAdvertise(displayName: String, onError: (String) -> Unit = {}) {
        sessionPayload = null
        rebuildBlob()
        startAdvertiseInternal(displayName, hasSession = false, onError)
    }

    private fun rebuildBlob() {
        sessionBlob = GattChunk.encodeBlob(sessionPayload.orEmpty(), advertiseName)
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertiseInternal(
        displayName: String,
        hasSession: Boolean,
        onError: (String) -> Unit,
    ) {
        stopAdvertise()
        val bt = adapter
        if (bt == null || !safeBluetoothEnabled(bt)) {
            onError("蓝牙未开启，无法广播本机")
            return
        }
        if (!RadioHelper.hasBluetoothLe(appContext)) {
            onError("本机不支持低功耗蓝牙广播")
            return
        }
        advertiseName = displayName.trim().ifBlank { "面对面快传" }
        rebuildBlob()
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
        val clipped = Utf8Clip.clip(advertiseName, MAX_ADV_NAME_BYTES)
        var flags = if (hasSession) FLAG_HAS_SESSION else FLAG_PRESENCE
        if (clipped.truncated) {
            flags = (flags.toInt() or FLAG_NAME_TRUNCATED.toInt()).toByte()
        }
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addServiceData(ParcelUuid(SERVICE_UUID), byteArrayOf(flags))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(ParcelUuid(NAME_UUID), clipped.bytes)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) = Unit
            override fun onStartFailure(errorCode: Int) {
                onError("蓝牙广播失败（$errorCode）")
            }
        }
        advertiseCallback = cb
        try {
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
                        val value = valueForRead(characteristic.uuid, offset)
                        server.sendResponse(
                            device,
                            requestId,
                            BluetoothGatt.GATT_SUCCESS,
                            offset,
                            value,
                        )
                    }

                    override fun onCharacteristicWriteRequest(
                        device: BluetoothDevice?,
                        requestId: Int,
                        characteristic: BluetoothGattCharacteristic?,
                        preparedWrite: Boolean,
                        responseNeeded: Boolean,
                        offset: Int,
                        value: ByteArray?,
                    ) {
                        val server = gattServer ?: return
                        if (device == null || characteristic == null) return
                        when (characteristic.uuid) {
                            CHAR_OFFSET_UUID -> {
                                if (value != null && value.size >= 2) {
                                    chunkOffset = GattChunk.parseOffset(value)
                                }
                            }
                            CHAR_CONTROL_UUID -> {
                                if (value?.firstOrNull() == CONTROL_NEED_HOTSPOT) {
                                    handler.post { onNeedHotspotFallback?.invoke() }
                                }
                            }
                        }
                        if (responseNeeded) {
                            server.sendResponse(
                                device,
                                requestId,
                                BluetoothGatt.GATT_SUCCESS,
                                offset,
                                value,
                            )
                        }
                    }
                },
            )
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            fun readChar(uuid: UUID) = BluetoothGattCharacteristic(
                uuid,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
            fun writeChar(uuid: UUID) = BluetoothGattCharacteristic(
                uuid,
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            service.addCharacteristic(readChar(CHAR_PAYLOAD_UUID))
            service.addCharacteristic(readChar(CHAR_NAME_UUID))
            service.addCharacteristic(readChar(CHAR_LEN_UUID))
            service.addCharacteristic(readChar(CHAR_CHUNK_UUID))
            service.addCharacteristic(writeChar(CHAR_OFFSET_UUID))
            service.addCharacteristic(writeChar(CHAR_CONTROL_UUID))
            gattServer?.addService(service)
        } catch (_: SecurityException) {
            onError("缺少蓝牙连接权限，无法提供会话信息")
        } catch (e: Exception) {
            onError(e.message ?: "无法启动蓝牙服务")
        }
    }

    private fun valueForRead(uuid: UUID, offset: Int): ByteArray {
        val full = when (uuid) {
            CHAR_PAYLOAD_UUID -> (sessionPayload ?: "").toByteArray(Charsets.UTF_8)
            CHAR_NAME_UUID -> advertiseName.toByteArray(Charsets.UTF_8)
            CHAR_LEN_UUID -> GattChunk.lengthPrefix(sessionBlob.size)
            CHAR_CHUNK_UUID -> GattChunk.slice(sessionBlob, chunkOffset, GattChunk.DEFAULT_CHUNK)
            else -> ByteArray(0)
        }
        // CHAR_CHUNK already returns a window; other chars honor ATT offset for long reads.
        if (uuid == CHAR_CHUNK_UUID || uuid == CHAR_LEN_UUID) return full
        return if (offset >= full.size) ByteArray(0) else full.copyOfRange(offset, full.size)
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
        nameFetchInFlight.clear()
        val bt = adapter
        if (bt == null || !safeBluetoothEnabled(bt)) {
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
        val flag = serviceData?.firstOrNull()?.toInt() ?: 0
        val hasSession = (flag and FLAG_HAS_SESSION.toInt()) != 0
        val nameTruncated = (flag and FLAG_NAME_TRUNCATED.toInt()) != 0
        val nameBytes = record?.getServiceData(ParcelUuid(NAME_UUID))
        val advertised = when {
            nameBytes != null && nameBytes.isNotEmpty() && Utf8Clip.isWellFormed(nameBytes) ->
                String(nameBytes, Charsets.UTF_8).trim()
            else -> ""
        }
        val existing = found["ble:$address"]
        val name = when {
            existing != null && existing.displayName.isNotBlank() && existing.displayName != "蓝牙设备" &&
                !nameTruncated -> existing.displayName
            advertised.isNotBlank() -> advertised
            else -> "蓝牙设备"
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
        handler.post { publish(onDevices) }
        if (nameTruncated || advertised.isBlank()) {
            fetchNameAsync(address, onDevices)
        }
    }

    private fun publish(onDevices: (List<NearbyDevice>) -> Unit) {
        onDevices(
            found.values.sortedWith(
                compareByDescending<NearbyDevice> { it.hasSession }.thenBy { it.displayName },
            ),
        )
    }

    private fun fetchNameAsync(address: String, onDevices: (List<NearbyDevice>) -> Unit) {
        if (!nameFetchInFlight.add(address)) return
        Thread {
            try {
                val blob = fetchBlob(address, timeoutMs = 8_000L)
                val decoded = GattChunk.decodeBlob(blob)
                val full = decoded.displayName.trim()
                if (full.isNotBlank()) {
                    val current = found["ble:$address"]
                    if (current != null) {
                        found["ble:$address"] = current.copy(displayName = full)
                        handler.post { publish(onDevices) }
                    }
                }
            } catch (_: Exception) {
            } finally {
                nameFetchInFlight.remove(address)
            }
        }.start()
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

    fun fetchPayload(bleAddress: String, timeoutMs: Long = 16_000L): QrPayload {
        val blob = fetchBlob(bleAddress, timeoutMs)
        val decoded = try {
            GattChunk.decodeBlob(blob)
        } catch (_: Exception) {
            throw IllegalStateException("蓝牙会话信息无效，请让对方刷新发送页或改用扫码")
        }
        val raw = decoded.payload.trim()
        if (raw.isBlank()) {
            throw IllegalStateException("对方尚未开始发送。请让对方点「发送文件」并出现等待页后再选")
        }
        return QrPayload.tryDecode(raw)
            ?: throw IllegalStateException("蓝牙会话信息无效，请让对方刷新发送页或改用扫码")
    }

    fun requestHotspotFallback(bleAddress: String, timeoutMs: Long = 8_000L) {
        runGattSession(bleAddress, timeoutMs) { gatt, stepDone, errorRef ->
            object : SessionDriver {
                override fun onReady(gatt: BluetoothGatt) {
                    val control = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_CONTROL_UUID)
                    if (control == null) {
                        errorRef.set("对方不支持自动切换临时通道")
                        stepDone()
                        return
                    }
                    control.value = byteArrayOf(CONTROL_NEED_HOTSPOT)
                    if (!gatt.writeCharacteristic(control)) {
                        errorRef.set("请求对方开启临时 Wi-Fi 失败")
                        stepDone()
                    }
                }

                override fun onWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                    if (characteristic.uuid != CHAR_CONTROL_UUID) return
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        errorRef.set("请求对方开启临时 Wi-Fi 失败（$status）")
                    }
                    try {
                        gatt.disconnect()
                    } catch (_: Exception) {
                    }
                    stepDone()
                }
            }
        }
    }

    private fun fetchBlob(bleAddress: String, timeoutMs: Long): ByteArray {
        val assembled = AtomicReference<ByteArray?>(null)
        runGattSession(bleAddress, timeoutMs) { _, stepDone, errorRef ->
            object : SessionDriver {
                private var expected = -1
                private val chunks = mutableListOf<ByteArray>()
                private var offset = 0

                override fun onReady(gatt: BluetoothGatt) {
                    val lenChar = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_LEN_UUID)
                    if (lenChar == null) {
                        errorRef.set("对方未提供可连接会话，请让对方先点「发送文件」并等待")
                        stepDone()
                        return
                    }
                    if (!gatt.readCharacteristic(lenChar)) {
                        errorRef.set("读取连接信息长度失败")
                        stepDone()
                    }
                }

                override fun onRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int,
                ) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        errorRef.set("读取连接信息失败（$status）")
                        stepDone()
                        return
                    }
                    when (characteristic.uuid) {
                        CHAR_LEN_UUID -> {
                            expected = try {
                                GattChunk.parseLengthPrefix(value)
                            } catch (_: Exception) {
                                errorRef.set("连接信息长度无效")
                                stepDone()
                                return
                            }
                            if (expected <= 0) {
                                errorRef.set("对方尚未开始发送。请让对方点「发送文件」并出现等待页后再选")
                                stepDone()
                                return
                            }
                            writeOffsetAndReadChunk(gatt, 0)
                        }
                        CHAR_CHUNK_UUID -> {
                            chunks += value
                            offset += value.size
                            if (offset >= expected || value.isEmpty()) {
                                try {
                                    assembled.set(GattChunk.assemble(chunks, expected))
                                } catch (e: Exception) {
                                    errorRef.set(e.message ?: "连接信息重组失败")
                                }
                                try {
                                    gatt.disconnect()
                                } catch (_: Exception) {
                                }
                                stepDone()
                            } else {
                                writeOffsetAndReadChunk(gatt, offset)
                            }
                        }
                    }
                }

                override fun onWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    if (characteristic.uuid != CHAR_OFFSET_UUID) return
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        errorRef.set("写入读取偏移失败（$status）")
                        stepDone()
                        return
                    }
                    val chunk = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_CHUNK_UUID)
                    if (chunk == null || !gatt.readCharacteristic(chunk)) {
                        errorRef.set("分块读取连接信息失败")
                        stepDone()
                    }
                }

                private fun writeOffsetAndReadChunk(gatt: BluetoothGatt, next: Int) {
                    val offsetChar = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_OFFSET_UUID)
                    if (offsetChar == null) {
                        errorRef.set("对方未提供分块读取接口")
                        stepDone()
                        return
                    }
                    offsetChar.value = GattChunk.offsetBytes(next)
                    if (!gatt.writeCharacteristic(offsetChar)) {
                        errorRef.set("无法请求下一块连接信息")
                        stepDone()
                    }
                }
            }
        }
        return assembled.get()
            ?: throw IllegalStateException("通过蓝牙获取连接信息失败，请靠近对方后重试，或改用扫码")
    }

    private interface SessionDriver {
        fun onReady(gatt: BluetoothGatt)
        fun onRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) = Unit

        fun onWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) = Unit
    }

    @SuppressLint("MissingPermission")
    private fun runGattSession(
        bleAddress: String,
        timeoutMs: Long,
        driverFactory: (BluetoothGatt?, () -> Unit, AtomicReference<String?>) -> SessionDriver,
    ) {
        val bt = adapter ?: throw IllegalStateException("蓝牙不可用")
        if (!safeBluetoothEnabled(bt)) throw IllegalStateException("请先打开蓝牙")
        val device = try {
            bt.getRemoteDevice(bleAddress)
        } catch (_: Exception) {
            throw IllegalStateException("无效的蓝牙设备地址")
        }
        val latch = CountDownLatch(1)
        val errorRef = AtomicReference<String?>(null)
        val gattRef = AtomicReference<BluetoothGatt?>(null)
        val finished = AtomicBoolean(false)
        val driverRef = AtomicReference<SessionDriver?>(null)

        fun finish() {
            if (finished.compareAndSet(false, true)) {
                latch.countDown()
            }
        }

        val driver = driverFactory(null, { finish() }, errorRef)
        driverRef.set(driver)

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    errorRef.set("蓝牙连接失败（$status）")
                    finish()
                    return
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        if (!gatt.requestMtu(517)) {
                            gatt.discoverServices()
                        }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> finish()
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
                driverRef.get()?.onReady(gatt)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: ByteArray(0)
                driverRef.get()?.onRead(gatt, characteristic, value, status)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                driverRef.get()?.onRead(gatt, characteristic, value, status)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                driverRef.get()?.onWrite(gatt, characteristic, status)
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
    }

    fun shutdown() {
        stopScan()
        stopAdvertise()
        found.clear()
        onNeedHotspotFallback = null
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40001")
        val NAME_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40002")
        val CHAR_PAYLOAD_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40003")
        val CHAR_NAME_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40004")
        val CHAR_LEN_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40005")
        val CHAR_CHUNK_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40006")
        val CHAR_OFFSET_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40007")
        val CHAR_CONTROL_UUID: UUID = UUID.fromString("8f0e1a10-5c4b-4f3a-9d2e-a1b2c3d40008")

        private const val FLAG_PRESENCE: Byte = 0
        private const val FLAG_HAS_SESSION: Byte = 1
        private const val FLAG_NAME_TRUNCATED: Byte = 2
        private const val CONTROL_NEED_HOTSPOT: Byte = 1
        /** Stay within BLE scan-response budget after UUID overhead. */
        const val MAX_ADV_NAME_BYTES = 18

        /** Android 12+ may throw if BLUETOOTH_CONNECT is not granted yet. */
        private fun safeBluetoothEnabled(adapter: BluetoothAdapter): Boolean {
            return try {
                adapter.isEnabled
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
        }
    }
}
