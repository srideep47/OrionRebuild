package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.invisibleToUser
import kotlinx.coroutines.delay

internal val LocalOverviewVisible = staticCompositionLocalOf<State<String>?> { null }

@Composable
internal fun DesktopBackHandler(overlay: State<String>, hasWindow: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = overlay.value.isNotEmpty() || hasWindow, onBack = onBack)
}

/** Keep visibility reads local to the overlay. While hidden, the grid cannot draw or intercept taps. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun OverviewLayer(
    overlay: State<String>,
    largeDesk: Boolean,
    allowCache: Boolean,
    content: @Composable (customize: () -> Unit) -> Unit,
) {
    val visible = overlay.value == "switcher"
    var warm by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(false) }
    val reuse = allowCache && !edited
    LaunchedEffect(visible, reuse, overlay.value, largeDesk) {
        if (visible) warm = reuse else {
            if (reuse && overlay.value.isEmpty()) {
                // Precompose only on a quiet, roomy desktop. This is a single warm-up,
                // never a periodic timer, and is cancelled on trim, interaction or pause.
                if (largeDesk && !warm) {
                    delay(800)
                    warm = true
                }
                // On a large idle workspace keep the grid until lifecycle, memory or work
                // changes. Expiring it during foreground use causes a cold draw after reading.
                if (warm && largeDesk) return@LaunchedEffect
                if (warm) delay(12_000)
            }
            warm = false
            edited = false
        }
    }
    if (visible || (warm && reuse && overlay.value.isEmpty())) {
        val texture = largeDesk && reuse
        // Unplacing a lazy grid forces work on every reopen. Keep an idle, untouched grid
        // outside the viewport for a short interval. Never retain a keyboard-focused grid.
        val accessibility = if (visible) Modifier else Modifier.clearAndSetSemantics { invisibleToUser() }
        Box(Modifier
            .graphicsLayer {
                // Twice the width: beside a camera cutout the screen goes on past this box.
                translationX = if (overlay.value == "switcher") 0f else size.width * 2f
                compositingStrategy = if (texture && OverviewCache.fits(size.width, size.height)) {
                    CompositingStrategy.Offscreen
                } else CompositingStrategy.Auto
            }
            .focusProperties {
                enter = { if (overlay.value == "switcher") FocusRequester.Default else FocusRequester.Cancel }
            }
            .onFocusChanged { if (it.hasFocus) edited = true }
            .focusGroup()
            .then(accessibility)
        ) {
            CompositionLocalProvider(LocalOverviewVisible provides overlay) {
                content { edited = true }
            }
        }
    }
}

/** Check headroom once per retained grid. A trim veto lasts until that grid is disposed. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
@Composable
internal fun rememberTextureBudget(): Boolean {
    val app = LocalContext.current.applicationContext
    var available by remember { mutableStateOf(false) }
    var trimmed by remember { mutableStateOf(false) }
    DisposableEffect(app) {
        val listener = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() { trimmed = true }
            override fun onTrimMemory(level: Int) { trimmed = true }
        }
        app.registerComponentCallbacks(listener)
        onDispose { app.unregisterComponentCallbacks(listener) }
    }
    LaunchedEffect(app) {
        available = withContext(Dispatchers.IO) {
            val manager = app.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            OverviewCache.hasRoom(manager.isLowRamDevice, info.lowMemory, info.availMem, info.threshold)
        }
    }
    return available && !trimmed
}
