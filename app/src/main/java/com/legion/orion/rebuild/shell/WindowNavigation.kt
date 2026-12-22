package com.legion.orion.rebuild.shell

internal enum class WindowAction { Focus, Minimize, Restore, Maximize, Float }

/** A split pair moves as a unit. Never reopen closed windows or touch another workspace's pane. */
internal fun ShellState.navigateWindow(id: String, action: WindowAction, project: String? = null): ShellState {
    val target = windows.singleOrNull { it.id == id && it.open && (project == null || it.projectId == project) }
        ?: throw IllegalArgumentException("No matching open window.")
    val group = target.ui["group"]?.takeIf { it.isNotBlank() }
    if (action == WindowAction.Maximize || action == WindowAction.Float) {
        require(group == null) { "Unsplit the pair before changing one window's mode." }
        return setDesktopMode(id, target.ui["group"], if (action == WindowAction.Float) "float" else "max")
    }
    val members = if (group == null) listOf(target)
        else windows.filter { it.open && it.ui["group"] == group }
    require(project == null || members.all { it.projectId == project }) {
        "This split includes a window outside the current project."
    }
    val ids = members.mapTo(mutableSetOf()) { it.id }
    if (action == WindowAction.Minimize) {
        if (members.all { it.ui["min"] == "1" }) return this
        val next = if (activeId !in ids) activeId
            else windows.firstOrNull { it.id !in ids && it.open && it.ui["min"] != "1" }?.id
        return copy(
            windows = windows.map { if (it.id in ids) it.copy(ui = it.ui + ("min" to "1")) else it },
            activeId = next, navigationVersion = navigationVersion + 1,
        )
    }
    val front = listOf(target) + members.filterNot { it.id == id }
    if (activeId == id && front.all { it.ui["min"] != "1" } && windows.take(front.size) == front) return this
    return copy(
        windows = front.map { it.copy(ui = it.ui - "min") } + windows.filterNot { it.id in ids },
        activeId = id, navigationVersion = navigationVersion + 1,
    )
}
