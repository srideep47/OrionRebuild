package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType

/** An encrypted checkpoint belongs to one open buffer per project and path. */
internal fun editorOwner(
    windows: List<ShellWindow>, sessions: Map<String, ProjectState>, projectId: String, path: String,
): ShellWindow? = windows.firstOrNull { window ->
    window.open && window.type == WindowType.Editor && window.projectId == projectId &&
        sessions[window.id]?.openDocuments?.any { it.relativePath == path } == true
}

/** Prefer the saved window before its lazy session has started. Live tabs always win. */
internal fun savedEditorWindow(
    windows: List<ShellWindow>, sessions: Map<String, ProjectState>, projectId: String, path: String,
): ShellWindow? = windows.firstOrNull {
    it.open && it.type == WindowType.Editor && it.projectId == projectId &&
        it.id !in sessions && it.ui["document"] == path
}

/** Closing the last source tab leaves the editor window available for the next run. */
internal fun demoEditor(
    windows: List<ShellWindow>, sessions: Map<String, ProjectState>, projectId: String, preview: ShellWindow?,
): ShellWindow? {
    val group = preview?.ui?.get("group")?.takeIf { it.isNotBlank() }
    return editorOwner(windows, sessions, projectId, "index.html")
        ?: savedEditorWindow(windows, sessions, projectId, "index.html")
        ?: windows.firstOrNull {
            it.open && it.type == WindowType.Editor && it.projectId == projectId &&
                group != null && it.ui["group"] == group && DEMO_SOURCE in it.ui
        }
}

/** A save may finish after typing, switching tabs or reopening the same path. */
internal fun ProjectState.finishEditorSave(saved: WorkspaceDocument): ProjectState {
    val tab = openDocuments.firstOrNull { it.bufferId == saved.bufferId } ?: return this
    if (tab.savedText != saved.savedText) return this
    val next = tab.copy(savedText = saved.text)
    return copy(
        openDocuments = openDocuments.map { if (it === tab) next else it },
        document = if (document?.bufferId == saved.bufferId) next else document,
    )
}
