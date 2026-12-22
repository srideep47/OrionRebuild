package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.ui.theme.OrionJobState

/** Window job IDs are appended on registration. Only follow a link to an earlier
 * record owned by this same window. This also bounds traversal on malformed snapshots.
 * Tab IDs are regenerated on launch, so two tabs are related only by a valid link. */
internal class SessionRestarts(shell: ShellState) {
    private val root = mutableMapOf<String, String>()
    private val latest = mutableMapOf<String, String>()
    private val active = mutableMapOf<String, MutableList<String>>()

    init {
        val records = shell.jobs.associateBy { it.id }
        val ambiguous = shell.jobs.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        val owners = shell.windows.groupingBy { it.id }.eachCount()
        for (owner in shell.windows) {
            if (owners[owner.id] != 1) continue
            val counts = owner.jobIds.groupingBy { it }.eachCount()
            for (id in owner.jobIds) {
                if (id.isBlank() || id in ambiguous || counts[id] != 1) continue
                val job = records[id] ?: continue
                if (job.windowId != owner.id || job.projectId != owner.projectId ||
                    (job.kind != JobKind.Terminal && job.kind != JobKind.Server)) continue
                val parent = job.details[RESTART_OF]?.let(records::get)
                val family = when {
                    parent == null && RESTART_OF !in job.details -> id
                    parent == null || !job.continues(parent) -> continue
                    else -> root[parent.id] ?: continue
                }
                root[id] = family
                if (job.state == OrionJobState.Interrupted) latest[family] = id
                if (job.active) active.getOrPut(family) { mutableListOf() }.add(id)
            }
        }
    }

    private fun ShellJob.continues(parent: ShellJob): Boolean {
        if (parent.state != OrionJobState.Interrupted && parent.state != OrionJobState.Failed) return false
        if (windowId != parent.windowId || projectId != parent.projectId || kind != parent.kind ||
            details[LINUX_APP_ID] != parent.details[LINUX_APP_ID] || isExtraTab != parent.isExtraTab ||
            details["shell"] != parent.details["shell"]) return false
        val app = details[LINUX_APP_ID]
        if (app != null) return app.isNotBlank() && !isExtraTab && "shell" !in details
        return kind == JobKind.Terminal && details["shell"] in setOf("ubuntu", "android") &&
            (!isExtraTab || (!details["terminalTab"].isNullOrBlank() && !parent.details["terminalTab"].isNullOrBlank()))
    }

    fun replaced(job: ShellJob): Boolean = job.state == OrionJobState.Interrupted &&
        root[job.id]?.let { latest[it] != job.id } == true

    fun busy(job: ShellJob, except: String? = null): Boolean =
        root[job.id]?.let { active[it] }?.any { it != except } == true
}

/** Keep the latest interruption actionable, retaining all earlier records in History.
 * A failed retry alone does not count as a replacement interruption. */
internal fun ShellState.mergeInterruptedRestarts(): ShellState {
    if (jobs.none { it.state == OrionJobState.Interrupted && RESTART_OF in it.details }) return this
    val sessions = SessionRestarts(this)
    val older = jobs.filter { !it.seen && sessions.replaced(it) }
    return if (older.isEmpty()) this else dismissInterrupted(older)
}
