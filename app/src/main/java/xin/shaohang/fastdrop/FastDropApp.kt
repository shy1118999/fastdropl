package xin.shaohang.fastdrop

import android.app.Application
import xin.shaohang.fastdrop.session.TransferCoordinator

class FastDropApp : Application() {
    lateinit var coordinator: TransferCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        coordinator = TransferCoordinator(this)
    }
}
