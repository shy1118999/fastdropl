package xin.shaohang.fastdrop.net

import android.annotation.SuppressLint
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import xin.shaohang.fastdrop.core.BleBeacon

data class BleSender(val sessionId: Int, val name: String, val address: String)

/**
 * Senders currently advertising over BLE, keyed by session because addresses rotate.
 * A scan that fails, or is not permitted yet, is tried again while collected.
 */
@SuppressLint("MissingPermission")
fun browseBle(context: Context): Flow<List<BleSender>> = callbackFlow {
    val found = LinkedHashMap<Int, BleSender>()
    val lastSeen = HashMap<Int, Long>()
    var active: BluetoothLeScanner? = null
    var retryAt = 0L
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getManufacturerSpecificData(BleBeacon.COMPANY_ID) ?: return
            val beacon = BleBeacon.decode(data) ?: return
            val sender = BleSender(beacon.sessionId, beacon.name.ifBlank { "附近设备" }, result.device.address)
            lastSeen[sender.sessionId] = SystemClock.elapsedRealtime()
            if (found.put(sender.sessionId, sender) != sender) trySend(found.values.toList())
        }

        override fun onScanFailed(errorCode: Int) {
            if (errorCode != SCAN_FAILED_ALREADY_STARTED) active = null
        }
    }

    // Scan callbacks also run on the main thread, so none of this needs locking.
    launch(Dispatchers.Main) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (active == null && now >= retryAt && Radios.canScanBluetooth(context)) {
                // Android throttles an app that starts more than five scans in 30 s.
                retryAt = now + 10_000
                active = startScan(context, callback)
            }
            // Forget senders that stopped advertising.
            val gone = found.keys.filter { (lastSeen[it] ?: 0) < now - 8_000 }
            gone.forEach { found.remove(it) }
            if (gone.isNotEmpty()) trySend(found.values.toList())
            delay(1_000)
        }
    }

    awaitClose { runCatching { active?.stopScan(callback) } }
}

/** Null when the scan could not be started. */
@SuppressLint("MissingPermission")
private fun startScan(context: Context, callback: ScanCallback): BluetoothLeScanner? {
    if (!Radios.isBluetoothOn(context)) return null
    val scanner = Radios.bluetoothAdapter(context)?.bluetoothLeScanner ?: return null
    return runCatching {
        scanner.startScan(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleIds.SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            callback,
        )
        scanner
    }.getOrNull()
}
