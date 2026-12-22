package com.legion.orion.rebuild.ui.shell

import android.hardware.display.DisplayManager
import android.view.View
import androidx.compose.runtime.*

internal fun View.desktopDisplay(): DesktopDisplay? =
    display?.takeIf { it.isValid }?.let { DesktopDisplay(it.displayId, it.rotation) }

/** A 180 degree rotation or a move to an equal-size display can leave dp configuration unchanged. */
@Composable
internal fun rememberDesktopDisplay(view: View): DesktopDisplay? {
    var current by remember(view) { mutableStateOf(view.desktopDisplay()) }
    SideEffect { current = view.desktopDisplay() }
    DisposableEffect(view) {
        val manager = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener, View.OnAttachStateChangeListener {
            override fun onDisplayAdded(displayId: Int) { current = view.desktopDisplay() }
            override fun onDisplayRemoved(displayId: Int) { current = view.desktopDisplay() }
            override fun onDisplayChanged(displayId: Int) { current = view.desktopDisplay() }
            override fun onViewAttachedToWindow(v: View) { current = v.desktopDisplay() }
            override fun onViewDetachedFromWindow(v: View) { current = null }
        }
        view.addOnAttachStateChangeListener(listener)
        manager?.registerDisplayListener(listener, null)
        onDispose {
            manager?.unregisterDisplayListener(listener)
            view.removeOnAttachStateChangeListener(listener)
        }
    }
    return current
}
