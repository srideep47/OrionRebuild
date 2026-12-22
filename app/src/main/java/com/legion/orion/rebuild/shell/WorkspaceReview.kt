package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.OrionJobState

/** Navigation only. Neither the tool payload nor a response handler belongs in shell state. */
internal val ShellJob.reviewPending: Boolean
    get() = state == OrionJobState.NeedsYou && !requestId.isNullOrBlank() && !stopRequested &&
        kind == JobKind.Agent && when (input) {
            JobInput.Review -> !reviewProjectId.isNullOrBlank() && details["provider"] == "Orion"
            JobInput.AgentReview -> Agent.entries.any { it.name == details["provider"] }
            else -> false
        }

internal fun ShellState.beginReview(jobId: String, workspace: String, token: String, now: Long): ShellState {
    val job = jobs.singleOrNull { it.id == jobId } ?: return this
    if (job.kind != JobKind.Agent || job.details["provider"] != "Orion" || job.stopRequested ||
        job.state != OrionJobState.Running || job.input != null) return this
    val owner = windows.singleOrNull { it.id == job.windowId } ?: return this
    if (!owner.open || owner.type != WindowType.Agent || owner.ui["provider"] != "Orion" ||
        owner.ui["customProject"] != workspace || job.id !in owner.jobIds) return this
    val waiting = job.copy(reviewGeneration = job.reviewGeneration + 1, state = OrionJobState.NeedsYou, input = JobInput.Review, reviewProjectId = workspace,
        summary = "Review a workspace action in Orion Agent", requestId = token, seen = false, updatedAt = now)
    return copy(jobs = jobs.map { if (it.id == jobId) waiting else it })
}

internal fun ShellState.endReview(jobId: String, token: String, now: Long): ShellState {
    val job = jobs.singleOrNull { it.id == jobId } ?: return this
    if (job.input != JobInput.Review || job.requestId != token || !job.active) return this
    val running = job.copy(state = OrionJobState.Running, summary = "Running", input = null,
        requestId = null, reviewProjectId = null, seen = true, updatedAt = now)
    return copy(jobs = jobs.map { if (it.id == jobId) running else it })
}

internal enum class ReviewFailure { Changed, Unavailable }

internal data class ReviewNavigation(val state: ShellState, val failure: ReviewFailure? = null)

internal fun ShellState.reviewNavigation(expected: ShellJob): ReviewNavigation {
    fun unavailable() = ReviewNavigation(this, ReviewFailure.Unavailable)
    if (!expected.reviewPending) return unavailable()
    val job = jobs.singleOrNull { it.id == expected.id } ?: return unavailable()
    if (!job.reviewPending) return unavailable()
    if (job.input != expected.input || job.details["provider"] != expected.details["provider"] ||
        job.details["agentBuild"] != expected.details["agentBuild"] ||
        job.requestId != expected.requestId || job.reviewGeneration != expected.reviewGeneration ||
        job.startedAt != expected.startedAt || job.windowId != expected.windowId ||
        job.projectId != expected.projectId || job.reviewProjectId != expected.reviewProjectId) {
        return ReviewNavigation(this, ReviewFailure.Changed)
    }
    val target = windows.singleOrNull { it.id == job.windowId } ?: return unavailable()
    if (!target.open || target.type != WindowType.Agent || job.id !in target.jobIds ||
        target.ui["provider"] != job.details["provider"]) return unavailable()
    if (job.input == JobInput.AgentReview) {
        // Never convert a terminal or setup window to chat to satisfy a late review tap.
        if (target.projectId != job.projectId || target.ui["view"] != "chat" || target.ui["setup"] == "true" ||
            target.ui["agentBuild"] != job.details["agentBuild"] ||
            jobs.any { it.id != job.id && it.windowId == target.id && it.reviewPending }) return unavailable()
    } else if (target.ui["customProject"] != job.reviewProjectId) return unavailable()
    return ReviewNavigation(focusWindow(target.id, jump = true).updateWindow(target.id) { it.copy(ui = it.ui - "jobId") })
}
