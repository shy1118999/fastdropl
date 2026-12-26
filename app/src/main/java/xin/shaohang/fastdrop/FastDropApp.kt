package xin.shaohang.fastdrop

import android.app.Application
import android.util.Log
import xin.shaohang.fastdrop.session.TransferCoordinator

class FastDropApp : Application() {
    lateinit var coordinator: TransferCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        // Constructing the coordinator touches Wi-Fi / Bluetooth state. Those helpers
        // must tolerate missing runtime permissions so a cold start never crashes.
        try {
            coordinator = TransferCoordinator(this)
        } catch (t: Throwable) {
            Log.e(TAG, "TransferCoordinator init failed", t)
            throw t
        }
    }

    companion object {
        private const val TAG = "FastDropApp"
    }
}
