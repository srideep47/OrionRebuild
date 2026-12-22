package com.legion.orion.rebuild.shell

/** Pair open windows in one publication. A stale gesture must never resurrect a closed pane. */
internal fun ShellState.pairDesktopWindows(primary: String, partner: String, mode: String): ShellState {
    if (primary == partner || (mode != "left" && mode != "right")) return this
    val front = windows.singleOrNull { it.open && it.id == primary } ?: return this
    val other = windows.singleOrNull { it.open && it.id == partner } ?: return this
    val oldGroups = listOfNotNull(front.ui["group"], other.ui["group"]).filter(String::isNotBlank)
    val group = front.ui["group"]?.takeIf { it.isNotBlank() && it == other.ui["group"] }
        ?: "g" + java.util.UUID.randomUUID()
    val share = front.ui["splitShare"]?.takeIf { text ->
        text.toFloatOrNull()?.let { it > 0f && it < 1f } == true
    } ?: ".5"
    fun ShellWindow.tile(side: String) = copy(ui = ui + mapOf("mode" to side, "group" to group, "splitShare" to share))
    val updated = windows.map { window ->
        when {
            window.id == primary -> window.tile(mode)
            window.id == partner -> window.tile(if (mode == "left") "right" else "left")
            window.open && window.ui["group"] in oldGroups ->
                window.copy(ui = (window.ui - "group") + ("mode" to "max"))
            else -> window
        }
    }
    return copy(windows = updated).navigateWindow(primary, WindowAction.Focus)
}

/** Detach a tiled window and its previous partners without exposing a half-updated group. */
internal fun ShellState.setDesktopMode(id: String, expectedGroup: String?, mode: String): ShellState {
    val target = windows.singleOrNull { it.id == id && it.open } ?: return this
    if (mode !in setOf("left", "right", "max", "float") || target.ui["group"] != expectedGroup) return this
    val updated = windows.map { window ->
        val next = when {
            window.id == id -> mode
            !expectedGroup.isNullOrBlank() && window.open && window.ui["group"] == expectedGroup -> "max"
            else -> return@map window
        }
        window.copy(ui = (window.ui - "group") + ("mode" to next))
    }
    return copy(windows = updated).focusWindow(id, false)
}
