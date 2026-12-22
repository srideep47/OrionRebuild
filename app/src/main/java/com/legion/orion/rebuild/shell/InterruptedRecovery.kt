package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.Project

/** Apply the tap to exactly the interrupted records counted by the rendered control. */
internal fun ShellState.dismissInterrupted(reviewed: List<ShellJob>): ShellState {
    val shown = reviewed.filter { it.state == OrionJobState.Interrupted && !it.seen }.associateBy { it.id }
    if (shown.isEmpty()) return this
    val next = jobs.map { if (shown[it.id] == it) it.copy(seen = true) else it }
    if (next == jobs) return this
    return copy(jobs = next, recoveryPending = recoveryPending &&
        next.any { it.state == OrionJobState.Interrupted && !it.seen })
}

/** Keep only the reviewed owner and repository, never a whole workspace snapshot in a dialog. */
internal class RestartReview private constructor(
    val job: ShellJob, private val window: ShellWindow?, private val project: Project?,
) {
    companion object {
        fun capture(job: ShellJob, shell: ShellState, projects: List<Project>) = RestartReview(
            job, shell.windows.singleOrNull { it.id == job.windowId },
            projects.singleOrNull { it.id == job.projectId })
    }

    /** Recovery may reopen its own archive and set the initial view. Only the exact new
     * terminal job is allowed to appear between review and readiness. */
    fun agentReady(shell: ShellState, projects: List<Project>, terminalId: String? = null): Boolean {
        val original = window ?: return false
        if (job.kind != JobKind.Agent || job.details["setup"] == "true") return false
        val view = if (terminalId == null) "chat" else "terminal"
        if ((original.ui["view"] == "terminal") != (terminalId != null)) return false
        val ids = if (terminalId == null) original.jobIds else {
            val child = shell.jobs.singleOrNull { it.id == terminalId } ?: return false
            if (terminalId in original.jobIds || child.windowId != job.windowId ||
                child.projectId != job.projectId || child.kind != JobKind.Agent ||
                child.details[AGENT_TERMINAL] != "true" || child.details["provider"] != job.details["provider"] ||
                !child.active || child.stopRequested) return false
            original.jobIds + terminalId
        }
        val reopened = original.copy(open = true, jobIds = ids, ui = original.ui + ("view" to view))
        return RestartReview(job, reopened, project).resolve(shell, projects, terminalId) != null
    }

    fun sessionReady(shell: ShellState, projects: List<Project>, childId: String): Boolean {
        val original = window ?: return false
        if (job.kind != JobKind.Terminal && job.kind != JobKind.Server) return false
        val child = shell.jobs.singleOrNull { it.id == childId } ?: return false
        if (!child.active || child.stopRequested || childId in original.jobIds ||
            child.details[RESTART_OF] != job.id || child.kind != job.kind ||
            child.projectId != job.projectId || child.windowId != original.id ||
            child.details[LINUX_APP_ID] != job.details[LINUX_APP_ID] ||
            child.details["shell"] != job.details["shell"] || child.isExtraTab != job.isExtraTab) return false
        val expected = original.copy(open = true, jobIds = original.jobIds + childId)
        val owner = RestartReview(job, expected, project).resolve(shell, projects, childId) ?: return false
        return childId in owner.jobIds
    }

    fun resolve(shell: ShellState, projects: List<Project>, allowedActive: String? = null): ShellWindow? {
        val expected = window ?: return null
        if (job.state != OrionJobState.Failed && (job.state != OrionJobState.Interrupted || job.seen)) return null
        if (shell.jobs.singleOrNull { it.id == job.id } != job) return null
        if (job.projectId != null && (project == null || projects.singleOrNull { it.id == job.projectId } != project)) return null
        val owner = shell.windows.singleOrNull { it.id == expected.id } ?: return null
        if (owner.type != expected.type || owner.open != expected.open || owner.projectId != job.projectId ||
            expected.projectId != job.projectId || owner.archivedAt != expected.archivedAt) return null
        if ((!job.isExtraTab && owner.ui[LINUX_APP_ID] != job.details[LINUX_APP_ID]) ||
            expected.ui[LINUX_APP_ID] != owner.ui[LINUX_APP_ID]) return null
        if (job.kind == JobKind.Agent && (owner.type != WindowType.Agent ||
                owner.ui["provider"] != job.details["provider"] ||
                expected.ui["provider"] != owner.ui["provider"] ||
                expected.ui["view"] != owner.ui["view"] ||
                expected.ui["agentBuild"] != owner.ui["agentBuild"] ||
                job.details["agentBuild"]?.let { it != owner.ui["agentBuild"] } == true)) return null
        if (shell.jobs.any { it.id != allowedActive && job.blockedBy(it) }) return null
        if (job.isExtraTab && shell.jobs.any { it.active && it.windowId == owner.id && it.isExtraTab && it.id != allowedActive } &&
            SessionRestarts(shell).busy(job, allowedActive)) return null
        if (!job.isExtraTab && owner.jobIds != expected.jobIds) {
            // A different extra tab may have registered while the primary PTY was starting.
            if (job.kind != JobKind.Terminal || LINUX_APP_ID in job.details) return null
            val extras = shell.jobs.filter { it.windowId == owner.id && it.isExtraTab }.mapTo(hashSetOf()) { it.id }
            if (owner.jobIds.filterNot { it in extras } != expected.jobIds.filterNot { it in extras }) return null
        }
        return owner
    }
}

internal const val RESTART_OF = "restartOf"
internal val ShellJob.isExtraTab get() = kind == JobKind.Terminal && "terminalTab" in details

internal fun ShellJob.blockedBy(other: ShellJob): Boolean {
    if (!other.active || other.windowId != windowId) return false
    if (other.details[RESTART_OF] == id) return true
    if (kind != JobKind.Terminal || LINUX_APP_ID in details) return true
    return !isExtraTab && !other.isExtraTab
}

// The primary shell must claim its window before extra tabs create their own jobs.
internal fun List<ShellJob>.primaryBeforeTabs() = sortedBy { if ("terminalTab" in it.details) 1 else 0 }
