package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow

internal fun ShellWindow.desktopMode(compact: Boolean): String = ui["mode"] ?: if (compact) "max" else "float"

internal fun ShellState.unminimizedWindows() = windows.filter { it.open && it.ui["min"] != "1" }

/** Front to back. Transition underlays and exiting frames never accept window commands. */
internal class DesktopStack(visible: List<ShellWindow>, compact: Boolean) {
    private val cover = visible.indexOfFirst { it.desktopMode(compact) == "max" }
    val coverId = visible.getOrNull(cover)?.id
    val onScreen = if (cover < 0) visible else visible.take(cover + 1)
    val ids = onScreen.mapTo(mutableSetOf()) { it.id }
}

internal fun ShellState.onScreenIds(layout: WindowSpace): Set<String> =
    DesktopStack(unminimizedWindows(), layout.compact).ids


// Only retain passive screens. Editors, chats, web views, terminal sessions and
// renderers must keep their normal disposal and focus lifecycle.
internal fun ShellWindow.passiveScreen() = open && ui["group"] == null &&
    desktopMode(true) == "max" && ui["jobId"].isNullOrEmpty() &&
    (type == WindowType.Settings || (type == WindowType.Agent && projectId == null &&
        ui["askOrion"] == null && ui["view"] == null))

/**
 * Full-screen Compose tools that can stay composed off screen after use. Web pages, terminals, video and
 * other native renderers are left out: they keep their own lifecycle and would go on working unseen.
 */
internal fun ShellWindow.keepsWarm() = open && ui["group"].isNullOrEmpty() && desktopMode(true) == "max" &&
    ui["jobId"].isNullOrEmpty() && type in setOf(WindowType.Settings, WindowType.Files, WindowType.Git, WindowType.Build)

/** How many recently used windows stay warm. Phones with little free memory rebuild instead. */
internal fun warmWindowBudget(context: android.content.Context): Int {
    val manager = context.getSystemService(android.app.ActivityManager::class.java) ?: return 0
    val info = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    return if (manager.isLowRamDevice || info.lowMemory) 0 else if (info.totalMem > 6L shl 30) 4 else 2
}
