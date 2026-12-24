package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.ui.theme.*

/** A screen other than the phone's own that Android lets apps use. */
internal class Monitor(val id: Int, val name: String)

internal object Monitors {
    fun find(context: Context): List<Monitor> {
        val displays = context.getSystemService(DisplayManager::class.java).displays
        return displays.filter { it.displayId != Display.DEFAULT_DISPLAY && it.isValid && usable(context, it) }.map { Monitor(it.displayId, it.name) }
    }

    private fun usable(context: Context, display: Display): Boolean {
        if (display.flags and Display.FLAG_PRIVATE != 0) return false
        val intent = Intent(context, MainActivity::class.java)
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.getSystemService(ActivityManager::class.java).isActivityStartAllowedOnDisplay(context, display.displayId, intent)
    }

    /** Takes the whole desktop to another screen. Windows and running work are kept by the shell, not by the screen. */
    fun move(context: Context, display: Int): Boolean = runCatching {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
    }.isSuccess
}

@Composable
internal fun rememberMonitors(): List<Monitor> {
    val view = LocalView.current
    var found by remember { mutableStateOf(Monitors.find(view.context)) }
    DisposableEffect(view) {
        val manager = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) { found = Monitors.find(view.context) }
            override fun onDisplayRemoved(displayId: Int) { found = Monitors.find(view.context) }
            override fun onDisplayChanged(displayId: Int) = Unit
        }
        manager.registerDisplayListener(listener, null)
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    return found
}

/** Shown only when there is another screen: take Orion there, or bring it back. */
@Composable
internal fun MonitorRows(modifier: Modifier, color: Color, moved: () -> Unit) {
    val context = LocalContext.current
    val here = LocalView.current.display?.displayId ?: Display.DEFAULT_DISPLAY
    val away = here != Display.DEFAULT_DISPLAY
    val monitors = rememberMonitors().filter { it.id != here }
    if (monitors.isEmpty() && !away) return
    ListCard(modifier, color = color) {
        if (away) OrionRow("Bring Orion back to the phone", divider = monitors.isNotEmpty(), leading = { Icon(OrionIcons.Phone, null, Modifier.size(20.dp), tint = OrionColors.label) },
            onClick = { if (Monitors.move(context, Display.DEFAULT_DISPLAY)) moved() })
        monitors.forEachIndexed { index, monitor ->
            OrionRow("Move Orion to ${monitor.name}", subtitle = "Everything open comes along. Use a mouse and keyboard there.", divider = index < monitors.lastIndex,
                leading = { Icon(OrionIcons.Monitor, null, Modifier.size(20.dp), tint = OrionColors.accentText) },
                onClick = { if (Monitors.move(context, monitor.id)) moved() })
        }
    }
}

@Composable
internal fun ShortcutsSheet(dismiss: () -> Unit) = OrionSheet("Keyboard shortcuts", dismiss, subtitle = "Hold Ctrl + Alt, or the Windows key, and press") {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        ListCard(color = OrionColors.surface2) {
            deskShortcuts.forEachIndexed { index, it -> OrionRow(it.does, value = it.keys, divider = index < deskShortcuts.lastIndex) }
        }
        Text("The right mouse button opens the same menu as holding a finger.", Modifier.padding(top = 10.dp), style = OrionType.secondary)
    }
}

/**
 * The right mouse button opens the same menu that holding a finger does, everywhere in Orion. The press is passed on
 * as a finger that has already been held long enough. Terminals, Linux apps and web pages get the real button.
 */
internal class RightClick {
    private var held = false
    val waiting get() = held

    fun translate(root: View, event: MotionEvent, deliver: (MotionEvent) -> Boolean): Boolean? {
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) return null
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.buttonState and MotionEvent.BUTTON_SECONDARY == 0 || ownsMouse(root, event.rawX, event.rawY)) return null
                held = true
                return finger(event, MotionEvent.ACTION_DOWN, deliver)
            }
            MotionEvent.ACTION_MOVE -> return if (held) true else null
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!held) return null
                // The menu is open by now. A cancelled finger never also counts as a click.
                finger(event, MotionEvent.ACTION_CANCEL, deliver)
                held = false
                return true
            }
        }
        return if (held) true else null
    }

    private fun finger(event: MotionEvent, action: Int, deliver: (MotionEvent) -> Boolean): Boolean {
        val copy = MotionEvent.obtain(event.downTime, event.eventTime, action, event.x, event.y, event.metaState)
        return try { deliver(copy) } finally { copy.recycle() }
    }

    private fun ownsMouse(view: View, x: Float, y: Float): Boolean {
        if (!view.isShown || view.alpha == 0f) return false
        val at = IntArray(2).also(view::getLocationOnScreen)
        if (x < at[0] || y < at[1] || x >= at[0] + view.width || y >= at[1] + view.height) return false
        if (view is WebView || view.tag == OWNS_MOUSE || view.javaClass.name.endsWith("TerminalView")) return true
        return view is ViewGroup && (view.childCount - 1 downTo 0).any { ownsMouse(view.getChildAt(it), x, y) }
    }

    companion object { const val OWNS_MOUSE = "orion-owns-mouse" }
}

/** Compose asks how long a press must last at the moment of the press, so a right click needs no wait. */
internal class RightClickConfiguration(private val base: ViewConfiguration, private val click: RightClick) : ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = if (click.waiting) 1L else base.longPressTimeoutMillis
}

/** Android keeps some Windows-key combinations for itself, so each one also works with Ctrl+Alt. */
internal class DeskShortcut(val keys: String, val does: String, val code: Int)

internal val deskShortcuts = listOf(
    DeskShortcut("Space", "Search everything", KeyEvent.KEYCODE_SPACE), DeskShortcut("A", "Ask Orion", KeyEvent.KEYCODE_A),
    DeskShortcut("Tab", "All windows", KeyEvent.KEYCODE_TAB), DeskShortcut("D", "Show the desktop", KeyEvent.KEYCODE_D),
    DeskShortcut("T", "New terminal", KeyEvent.KEYCODE_T), DeskShortcut("E", "Files", KeyEvent.KEYCODE_E),
    DeskShortcut("N", "Another window of this app", KeyEvent.KEYCODE_N), DeskShortcut("W", "Close window", KeyEvent.KEYCODE_W),
    DeskShortcut("M", "Minimise window", KeyEvent.KEYCODE_M), DeskShortcut("↑", "Fill the desktop", KeyEvent.KEYCODE_DPAD_UP),
    DeskShortcut("↓", "Float window", KeyEvent.KEYCODE_DPAD_DOWN), DeskShortcut("←", "Left half", KeyEvent.KEYCODE_DPAD_LEFT),
    DeskShortcut("→", "Right half", KeyEvent.KEYCODE_DPAD_RIGHT), DeskShortcut("K", "Show these shortcuts", KeyEvent.KEYCODE_K),
)

internal fun shortcutGroup() = KeyboardShortcutGroup("Orion", deskShortcuts.map {
    KeyboardShortcutInfo(it.does, it.code, KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON) })
