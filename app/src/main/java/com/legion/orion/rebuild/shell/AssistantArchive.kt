package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState

internal const val ASK_ORION = "askOrion"
internal const val ASSISTANT_CREATED = "assistantCreatedAt"
internal const val ASSISTANT_CLOSED = "assistantClosedAt"
internal const val ARCHIVE_LIMIT = 24
/** Set while a session is put away. Opening it again brings it back to its agent's list. */
internal const val SESSION_ARCHIVED = "sessionArchived"

internal val ShellWindow.isAssistantWindow get() =
    type == WindowType.Agent && ui[ASK_ORION] == "1" && !ui["provider"].isNullOrBlank() && !isRetiredAgent

internal val ShellWindow.archivedAt: Long?
    get() = if (!open && isAssistantWindow) ui[ASSISTANT_CLOSED]?.toLongOrNull() else null

internal fun ShellWindow.closedAssistant(now: Long): ShellWindow {
    // Reopening history must not revive the automatic launch that follows tool installation.
    val restored = if (ui["agentSetupPending"] == "1") ui + ("view" to "chat") else ui
    return copy(open = false, pinned = false,
        ui = (restored - "agentSetupPending") + (ASSISTANT_CLOSED to now.toString()))
}

/** Retire draft-only entries first by age. Job owners remain available to Activity. */
internal fun List<ShellWindow>.boundArchive(): List<ShellWindow> {
    val archived = filter { it.archivedAt != null }
    if (archived.size <= ARCHIVE_LIMIT) return this
    val expired = archived.sortedByDescending { it.archivedAt }.drop(ARCHIVE_LIMIT)
        .mapTo(mutableSetOf()) { it.id }
    return mapNotNull {
        when {
            it.id !in expired -> it
            it.jobIds.isEmpty() -> null
            else -> it.copy(ui = it.ui - ASSISTANT_CLOSED)
        }
    }
}

internal fun ShellState.afterProcessRestart(now: Long): ShellState =
    (if (jobs.none { it.active }) copy(activeId = null)
    else copy(jobs = jobs.map {
        if (it.active) it.copy(state = OrionJobState.Interrupted, seen = false, updatedAt = now,
            summary = if (it.input == JobInput.Review ||
                (it.kind == JobKind.Agent && it.details["provider"] == "Orion" && it.state == OrionJobState.NeedsYou))
                "Review interrupted. Check the project before resending." else it.summary,
            input = null, stopRequested = false, requestId = null, reviewProjectId = null) else it
    }, recoveryPending = true)).mergeInterruptedRestarts()
