package com.legion.orion.rebuild

import com.legion.orion.rebuild.ui.theme.dimSheetEdges
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.legion.orion.rebuild.ui.theme.OrionActivitySpinner
import kotlinx.coroutines.launch
import androidx.activity.viewModels
import com.legion.orion.rebuild.ui.shell.AssistantEditors
import com.legion.orion.rebuild.ui.shell.LiveControlSlot
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.ProvideBackgroundStatus
import com.legion.orion.rebuild.ui.Workspace
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.shell.DraftDestination
import com.legion.orion.rebuild.ui.shell.LiveDraft
import com.legion.orion.rebuild.ui.shell.VoiceDecision
import com.legion.orion.rebuild.ui.shell.OrionScreenCapturer
import com.legion.orion.rebuild.ui.theme.OrionTheme

class MainActivity : ComponentActivity() {
    private val shell by lazy { ShellStore.get(application) }
    internal var deskPage: ((String) -> android.webkit.WebView?)? = null
    internal val desktopModel get() = workspace.value
    private val workspace = mutableStateOf<WorkspaceViewModel?>(null)

    internal val liveControls = LiveControlSlot()
    internal val desktopReadings by viewModels<com.legion.orion.rebuild.ui.shell.DesktopReadings>()
    internal val assistantEditors by viewModels<AssistantEditors>()
    internal var liveDesktopAvailable: (() -> Boolean)? = null
    internal var voiceDestination: (() -> DraftDestination)? = null
    internal var reviewVoiceDraft: ((LiveDraft, VoiceDecision.Choice?) -> VoiceDecision)? = null
    internal var focusLiveShortcut: (() -> Boolean)? = null
    internal var openingAssistantInput: ((Int) -> Boolean)? = null

    // Between Ctrl+Shift+A and the dialog taking focus, key events still target
    // the desktop. Keep plain typing out of the underlying editor or terminal.
    internal fun captureOpeningKey(event: KeyEvent): Boolean {
        val opening = openingAssistantInput
        if (opening != null && event.action == KeyEvent.ACTION_DOWN &&
            !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
            opening(event.unicodeChar)) return true
        return false
    }

    internal var deskKeys: ((KeyEvent) -> Boolean)? = null
    // Public in Android itself. Only the AndroidX subclass carries the library-only mark.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        event.action == KeyEvent.ACTION_DOWN && deskKeys?.invoke(event) == true || super.dispatchKeyEvent(event)

    private val rightClick = com.legion.orion.rebuild.ui.shell.RightClick()
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
        rightClick.translate(window.decorView, event) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(event)

    override fun onProvideKeyboardShortcuts(data: MutableList<android.view.KeyboardShortcutGroup>?, menu: android.view.Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data?.add(com.legion.orion.rebuild.ui.shell.shortcutGroup())
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        captureOpeningKey(event) || super.onKeyDown(keyCode, event)

    internal var askOrionShortcut: (() -> Boolean)? = null
    internal var closeEditorShortcut: (() -> Boolean)? = null

    // Android can reserve Meta+A for its own assistant. Handle this app-only chord even
    // when the desktop has no focused text field or the guest terminal owns keyboard focus.
    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            event.hasModifiers(KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)) {
            val shortcut = when (keyCode) {
                KeyEvent.KEYCODE_A -> askOrionShortcut
                KeyEvent.KEYCODE_L -> focusLiveShortcut
                KeyEvent.KEYCODE_W -> closeEditorShortcut
                else -> null
            }
            if (shortcut?.invoke() == true) return true
        }
        return super.onKeyShortcut(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Orion lays itself out behind the keyboard, so the composer can travel with it frame by frame.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Orion draws its own gesture bar. Android navigation remains available with an edge swipe.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
        if (savedInstanceState == null) shell.handleIntent(intent)
        lifecycleScope.launch {
            val model = WorkspaceViewModel.load(application)
            workspace.value = model
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) model.attachForegroundActivity(this@MainActivity)
        }
        setContent {
            ReportDrawnWhen { workspace.value != null }
            val holds = androidx.compose.ui.platform.LocalViewConfiguration.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides
                androidx.compose.runtime.remember(holds) { com.legion.orion.rebuild.ui.shell.RightClickConfiguration(holds, rightClick) }) {
            OrionTheme {
                ProvideBackgroundStatus {
                    com.legion.orion.rebuild.ui.shell.OrionLiveHost(this@MainActivity) {
                        val model = workspace.value
                        if (model == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { OrionActivitySpinner() }
                        } else {
                            androidx.compose.runtime.CompositionLocalProvider(
                                com.legion.orion.rebuild.ui.shell.LocalDesktopReadings provides desktopReadings
                            ) {
                                Box(Modifier.fillMaxSize().dimSheetEdges().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
                                    Workspace(model.state.collectAsStateWithLifecycle().value, model, shell)
                                }
                            }
                        }
                    }
                }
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
        workspace.value?.attachForegroundActivity(this)
        OrionScreenCapturer.attachActivity(this)
        shell.refreshNotificationPermission()
    }

    override fun onStop() {
        workspace.value?.flushEditorCheckpoints()
        super.onStop()
    }

    override fun onPause() {
        openingAssistantInput = null
        workspace.value?.detachForegroundActivity(this)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) openingAssistantInput = null
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) shell.refreshNotificationPermission()
    }
}
