package xin.shaohang.fastdrop

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.ui.FastDropRoot
import xin.shaohang.fastdrop.ui.theme.FastDropTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val coordinator = (application as FastDropApp).coordinator
        setContent {
            FastDropTheme {
                val state by coordinator.ui.collectAsStateWithLifecycle()
                LaunchedEffect(state.keepScreenOn) {
                    if (state.keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
                Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                    FastDropRoot(coordinator)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            val coordinator = (application as FastDropApp).coordinator
            coordinator.refreshVpn()
            coordinator.onRadioSettingsReturned()
        } catch (_: Exception) {
            // Radio probes must never take down the activity after returning from settings.
        }
    }
}
