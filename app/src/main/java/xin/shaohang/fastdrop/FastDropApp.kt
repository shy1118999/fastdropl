package xin.shaohang.fastdrop

import android.app.Application
import xin.shaohang.fastdrop.session.SessionManager

class FastDropApp : Application() {
    val sessions by lazy { SessionManager(this) }
}
