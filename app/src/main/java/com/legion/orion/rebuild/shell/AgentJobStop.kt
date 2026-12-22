package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState

/** Keep the identity and approval generation, without copying the transcript or progress log. */
internal data class AgentJobStop(
    val id: String,
    val windowId: String,
    val projectId: String?,
    val provider: String,
    val windowTitle: String,
    val jobTitle: String,
    val startedAt: Long,
    val state: OrionJobState,
    val input: JobInput?,
    val requestId: String?,
    val terminal: Boolean,
    val generation: Long,
    val build: String?,
) {
    fun currentIn(shell: ShellState): Boolean {
        val job = shell.jobs.singleOrNull { it.id == id } ?: return false
        val owner = shell.windows.singleOrNull { it.id == windowId } ?: return false
        return job.reviewStop(owner) == this
    }
}

private fun ShellJob.reviewStop(owner: ShellWindow): AgentJobStop? {
    if (!active || stopRequested || kind != JobKind.Agent || !owner.isAssistantWindow ||
        owner.id != windowId || projectId != owner.projectId || id !in owner.jobIds) return null
    val provider = owner.ui.getValue("provider")
    if (details["provider"]?.let { it != provider } == true) return null
    val workspace = if (provider == "Orion") owner.ui["customProject"]?.ifBlank { null } else projectId
    return AgentJobStop(id, windowId, workspace, provider, owner.title, title,
        startedAt, state, input, requestId, isOpenEndedSession, reviewGeneration, owner.ui["agentBuild"])
}

internal fun ShellState.agentJobStops(): List<AgentJobStop> {
    if (jobs.none { it.active && it.kind == JobKind.Agent }) return emptyList()
    val owners = windows.associateBy { it.id }
    return jobs.mapNotNull { job -> owners[job.windowId]?.let { job.reviewStop(it) } }
}
