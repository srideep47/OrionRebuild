package com.legion.orion.rebuild

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.ProvideBackgroundStatus
import com.legion.orion.rebuild.ui.Workspace
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.theme.OrionTheme

class MainActivity : ComponentActivity() {
    private val shell by lazy { ShellStore.get(application) }
    private val workspace by lazy { WorkspaceViewModel.get(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Orion draws its own gesture bar. Android navigation remains available with an edge swipe.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
        if (savedInstanceState == null) shell.handleIntent(intent)
        setContent {
            OrionTheme {
                ProvideBackgroundStatus {
                    Workspace(workspace.state.collectAsStateWithLifecycle().value, workspace, shell)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shell.handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        shell.refreshNotificationPermission()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) shell.refreshNotificationPermission()
    }
}
