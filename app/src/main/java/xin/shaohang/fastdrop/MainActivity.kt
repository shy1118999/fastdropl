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
import xin.shaohang.fastdrop.ui.App
import xin.shaohang.fastdrop.ui.FastDropTheme

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf(emptyList<Uri>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeShared(intent)
        val sessions = (application as FastDropApp).sessions
        setContent {
            FastDropTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        App(sessions, shared, onSharedConsumed = { shared = emptyList() })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    @Suppress("DEPRECATION")
    private fun takeShared(intent: Intent) {
        val typed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (typed) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                },
            )
            Intent.ACTION_SEND_MULTIPLE -> if (typed) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }.orEmpty()
            else -> emptyList()
        }
        // Another app must not be able to make us send our own private files.
        shared = uris.filter { it.scheme == "content" && it.authority != "$packageName.files" }
    }
}
