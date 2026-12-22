package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.Composable
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.ProjectState
import com.legion.orion.rebuild.ui.theme.AlertAction
import com.legion.orion.rebuild.ui.theme.OrionAlert

internal fun ProjectState?.hasUnsavedDocuments() =
    this != null && (document?.isDirty == true || openDocuments.any { it.isDirty })

internal data class UnsavedEditor(val window: ShellWindow, val path: String, val fileCount: Int)

/** Inspect at commit time, including after the overview's undo timer. Never close part of a blocked batch. */
internal fun ShellState.unsavedEditors(ids: Set<String>, sessions: Map<String, ProjectState>): List<UnsavedEditor> =
    windows.mapNotNull { window ->
        if (!window.open || window.id !in ids) return@mapNotNull null
        val session = sessions[window.id] ?: return@mapNotNull null
        val dirty = session.openDocuments.filter { it.isDirty }.mapTo(linkedSetOf()) { it.relativePath }
        val active = session.document?.takeIf { it.isDirty }?.relativePath
        if (active != null) dirty.add(active)
        val path = active ?: dirty.firstOrNull() ?: return@mapNotNull null
        UnsavedEditor(window, path, dirty.size)
    }

@Composable
internal fun EditorCloseGuard(
    blocked: List<UnsavedEditor>,
    cancel: () -> Unit,
    review: (UnsavedEditor) -> Unit,
) {
    val first = blocked.firstOrNull() ?: return
    val count = blocked.sumOf { it.fileCount }
    val file = first.path.substringAfterLast('/').take(64)
    OrionAlert(
        title = if (count == 1) "Unsaved changes in $file" else "$count files have unsaved changes",
        message = "All requested windows stayed open. Review and save your edits before closing.",
        onDismiss = cancel,
        actions = listOf(AlertAction("Keep open", cancel), AlertAction("Review edits", { review(first) }, primary = true)),
    )
}
