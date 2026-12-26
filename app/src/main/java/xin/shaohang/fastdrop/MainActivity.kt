package xin.shaohang.fastdrop

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xin.shaohang.fastdrop.core.TransferPhase
import xin.shaohang.fastdrop.core.TransferRole
import xin.shaohang.fastdrop.session.TransferCoordinator
import xin.shaohang.fastdrop.ui.FastDropRoot
import xin.shaohang.fastdrop.ui.theme.FastDropTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val coordinator = (application as FastDropApp).coordinator
        applyDebugPreview(intent, coordinator)
        setContent {
            FastDropTheme {
                val darkTheme = isSystemInDarkTheme()
                val view = LocalView.current
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !darkTheme
                    controller.isAppearanceLightNavigationBars = !darkTheme
                }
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyDebugPreview(intent, (application as FastDropApp).coordinator)
    }

    private fun applyDebugPreview(intent: Intent?, coordinator: TransferCoordinator) {
        if (!BuildConfig.DEBUG) return
        if (intent?.action != TransferCoordinator.DEBUG_UI_ACTION) return
        val phaseName = intent.getStringExtra("phase") ?: return
        val roleName = intent.getStringExtra("role") ?: TransferRole.SEND.name
        val phase = runCatching { TransferPhase.valueOf(phaseName) }.getOrNull() ?: return
        val role = runCatching { TransferRole.valueOf(roleName) }.getOrNull() ?: TransferRole.SEND
        coordinator.debugPreview(phase, role)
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
