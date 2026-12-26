package xin.shaohang.fastdrop.session

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xin.shaohang.fastdrop.data.DisplayName
import xin.shaohang.fastdrop.data.HistoryStore
import xin.shaohang.fastdrop.data.PickedFile
import xin.shaohang.fastdrop.service.TransferService

/** Process-wide owner of the current session, so it outlives any activity. */
class SessionManager(private val app: Application) {
    val history = HistoryStore(app)
    val displayName = DisplayName(app)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = current

    @OptIn(ExperimentalCoroutinesApi::class)
    val status: StateFlow<String?> = current
        .flatMapLatest { it?.status ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            var active = false
            status.collect {
                if (!active && it != null) TransferService.start(app)
                active = it != null
            }
        }
    }

    fun send(files: List<PickedFile>) {
        if (files.isEmpty()) return
        replace(SendSession(app, files, displayName.current(), history))
    }

    fun receive() = replace(ReceiveSession(app, displayName.current(), history))

    fun end() = replace(null)

    private fun replace(next: Session?) {
        current.value?.close()
        current.value = next
        next?.start()
    }
}
