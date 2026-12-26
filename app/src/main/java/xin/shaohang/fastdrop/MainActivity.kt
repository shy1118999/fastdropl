package xin.shaohang.fastdrop

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import xin.shaohang.fastdrop.core.SharedText
import xin.shaohang.fastdrop.ui.App
import xin.shaohang.fastdrop.ui.FastDropTheme
import xin.shaohang.fastdrop.ui.Request

class MainActivity : ComponentActivity() {
    private var request by mutableStateOf<Request?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent)
        val sessions = (application as FastDropApp).sessions
        setContent {
            FastDropTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        App(sessions, request, onRequestConsumed = { request = null })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent) {
        // Reopening from recents replays the old intent; it was already handled.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        request = when (intent.action) {
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> shared(intent)
            ACTION_PICK_FILES -> Request.PickFiles
            ACTION_RECEIVE -> Request.Receive
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun shared(intent: Intent): Request? {
        val typed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val uris = if (intent.action == Intent.ACTION_SEND) {
            listOfNotNull(
                if (typed) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                },
            )
        } else if (typed) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
        // A file may come with a caption; only text on its own is sent as text.
        if (uris.isEmpty()) {
            val content = SharedText.compose(
                intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(),
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            )
            return content?.let(Request::Text)
        }
        // Another app must not be able to make us send our own private files.
        val allowed = uris.filter { it.scheme == "content" && it.authority != "$packageName.files" }
        return if (allowed.isEmpty()) null else Request.Files(allowed)
    }

    private companion object {
        // Also named in res/xml/shortcuts.xml.
        const val ACTION_PICK_FILES = "xin.shaohang.fastdrop.action.PICK_FILES"
        const val ACTION_RECEIVE = "xin.shaohang.fastdrop.action.RECEIVE"
    }
}
