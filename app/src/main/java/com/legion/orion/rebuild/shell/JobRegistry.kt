package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

class JobRegistry internal constructor(private val store: ShellStore) {
    // Handles belong to this process only. A restored ID must never signal a recycled Linux PID.
    private val stops = mutableMapOf<String, () -> Unit>()
    private val responders = mutableMapOf<String, (String) -> Boolean>()

    fun start(windowId: String, kind: JobKind, title: String, summary: String = "",
              details: Map<String, String> = emptyMap(),
              durability: kotlinx.coroutines.CompletableDeferred<Unit>? = null, onStop: () -> Unit): String =
        startWithId(windowId, kind, title, summary, details, durability) { onStop() }

    // Bind cancellation to this invocation even when the same chat immediately starts another turn.
    internal fun startWithId(windowId: String, kind: JobKind, title: String, summary: String = "",
                            details: Map<String, String> = emptyMap(),
                            durability: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
                            onStop: (String) -> Unit): String = synchronized(store) {
        val window = requireNotNull(store.snapshot().windows.find { it.id == windowId }) { "The originating window was closed." }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val job = ShellJob(id, windowId, window.projectId, kind, title, summary, OrionJobState.Running, now, now, details.toMap())
        stops[id] = { onStop(id) }
        try {
            store.change(durability = durability) { s -> s.updateWindow(windowId) {
                it.copy(jobIds = it.jobIds + id, ui = it.ui - "jobId")
            }.copy(jobs = listOf(job) + s.jobs) }
        } catch (error: Exception) {
            stops.remove(id)
            throw error
        }
        id
    }

    fun updateSummary(id: String, summary: String) = synchronized(store) {
        val job = job(id) ?: return@synchronized
        // Streaming output must not replace the question while its response handler is live.
        if (job.state == OrionJobState.Running && job.summary != summary) {
            store.change(viewOnly = true) { it.replace(job.copy(summary = summary, updatedAt = System.currentTimeMillis())) }
        }
    }

    fun stop(id: String): Boolean = stop(id, null)

    internal fun stopReviewed(review: AgentJobStop): Boolean = stop(review.id, review)

    private fun stop(id: String, review: AgentJobStop?): Boolean {
        val cancel = synchronized(store) {
            if (review != null && !review.currentIn(store.snapshot())) return false
            val job = job(id) ?: return false
            val callback = stops[id] ?: return false
            if (!job.active || job.stopRequested) return false
            store.change { it.replace(job.copy(stopRequested = true, updatedAt = System.currentTimeMillis())) }
            callback
        }
        return dispatchStop(id, cancel)
    }

    /** Validate and claim the entire reviewed set before releasing the lock. Callbacks may
     * finish a job or start another one, so never enumerate live jobs during dispatch. */
    internal fun stopBatch(review: JobStopBatch): Int? {
        val callbacks = synchronized(store) {
            val shell = store.snapshot()
            if (review.targets.isEmpty() || !review.currentIn(shell)) return null
            val handles = review.targets.associate { it.id to (stops[it.id] ?: return null) }
            if (handles.size != review.targets.size) return null
            val now = System.currentTimeMillis()
            store.change { state ->
                state.copy(jobs = state.jobs.map {
                    if (it.id in handles) it.copy(stopRequested = true, updatedAt = now) else it
                })
            }
            handles
        }
        return callbacks.count { (id, cancel) -> dispatchStop(id, cancel) }
    }

    private fun dispatchStop(id: String, cancel: () -> Unit): Boolean {
        try {
            cancel()
        } catch (error: Exception) {
            synchronized(store) {
                val job = job(id)
                if (job != null && job.active) store.change {
                    it.replace(job.copy(stopRequested = false, reviewGeneration = job.reviewGeneration + 1,
                        summary = error.message ?: "Could not stop the process."))
                }
            }
            return false
        }
        return true
    }

    fun finish(id: String, exitCode: Int, summary: String = "") = synchronized(store) {
        val job = job(id) ?: return@synchronized
        if (!job.active) return@synchronized
        val state = if (exitCode == 0 || job.stopRequested) OrionJobState.Finished else OrionJobState.Failed
        val message = when {
            job.stopRequested -> "Stopped"
            summary.isNotBlank() -> summary
            else -> "Exited with code $exitCode"
        }
        // StateFlow may conflate Stop and Finished. Retain the reason for pending chat switches.
        val details = if (job.stopRequested && job.details[AGENT_TERMINAL] == "true")
            job.details + (TERMINAL_STOPPED to "true") else job.details
        val result = job.copy(state = state, summary = message, details = details, seen = false, stopRequested = false,
            input = null, requestId = null, reviewProjectId = null, updatedAt = System.currentTimeMillis())
        store.change { it.replace(result) }
        stops.remove(id)
        responders.remove(id)
        store.alerts.update(result)
        if (state == OrionJobState.Finished) store.alerts.finished(store.snapshot())
    }

    fun fail(id: String, summary: String) = finish(id, 1, summary)

    internal fun beginWorkspaceReview(id: String, workspace: String): () -> Unit {
        val token = UUID.randomUUID().toString()
        store.change { current ->
            val waiting = current.beginReview(id, workspace, token, System.currentTimeMillis())
            check(waiting !== current) { "Workspace changed before the tool could be reviewed." }
            waiting
        }
        return {
            synchronized(store) {
                if (job(id)?.requestId == token) {
                    store.change { it.endReview(id, token, System.currentTimeMillis()) }
                    store.alerts.cancel(id)
                }
            }
        }
    }

    /** A provider must explicitly report a live request and provide a real response handler. */
    fun awaitInput(id: String, type: JobInput, summary: String, onResponse: (String) -> Boolean): String? = synchronized(store) {
        val job = job(id) ?: return@synchronized null
        if (!job.active || job.stopRequested) return@synchronized null
        require(type != JobInput.Review)
        val waiting = job.copy(reviewGeneration = job.reviewGeneration + 1, state = OrionJobState.NeedsYou, input = type, seen = false,
            summary = summary, requestId = UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())
        store.change { it.replace(waiting) }
        if (type == JobInput.AgentReview) responders.remove(id) else responders[id] = onResponse
        store.alerts.update(waiting)
        waiting.requestId
    }

    /** Chat already answered or cancelled this exact prompt. Never invoke its handler again. */
    internal fun settleApproval(id: String, request: String) = synchronized(store) {
        val job = job(id) ?: return@synchronized
        if (job.kind != JobKind.Agent || job.state != OrionJobState.NeedsYou ||
            (job.input != JobInput.Approval && job.input != JobInput.AgentReview) || job.requestId != request) return@synchronized
        responders.remove(id)
        store.change { it.replace(job.copy(state = OrionJobState.Running, summary = "Running",
            input = null, requestId = null, seen = true, updatedAt = System.currentTimeMillis())) }
        store.alerts.cancel(id)
    }

    internal fun respond(id: String, value: String, expectedRequest: String): Boolean {
        val (request, handler) = synchronized(store) {
            val job = job(id) ?: return false
            if (job.state != OrionJobState.NeedsYou || job.stopRequested || value.isBlank()) return false
            if (job.input != JobInput.Approval && job.input != JobInput.Reply) return false
            if (job.requestId != expectedRequest) return false
            if (job.input == JobInput.Approval &&
                (value !in listOf("allow", "deny") || (value == "allow" && job.summary.isBlank()))) return false
            val callback = responders.remove(id) ?: return false
            job.requestId to callback
        }
        val accepted = runCatching { handler(value) }.getOrDefault(false)
        synchronized(store) {
            val current = job(id) ?: return accepted
            if (current.state != OrionJobState.NeedsYou || current.requestId != request) return accepted
            if (accepted) {
                store.change { it.replace(current.copy(state = OrionJobState.Running, summary = "Running",
                    input = null, requestId = null, seen = true, updatedAt = System.currentTimeMillis())) }
                store.alerts.cancel(id)
            } else responders[id] = handler
        }
        return accepted
    }

    fun markSeen(id: String) = synchronized(store) {
        val job = job(id) ?: return@synchronized
        if (!job.seen) store.change { it.replace(job.copy(seen = true)) }
        if (job.state != OrionJobState.NeedsYou) store.alerts.cancel(id)
        if (!job.seen && job.state == OrionJobState.Finished) store.alerts.finished(store.snapshot())
    }

    internal fun acknowledgeSession(review: RestartReview, projects: List<com.legion.orion.rebuild.workspace.Project>,
                                    childId: String) = synchronized(store) {
        if (!review.sessionReady(store.snapshot(), projects, childId)) return@synchronized
        if (review.job.state == OrionJobState.Interrupted) acknowledge(review.job.id)
        else markSeen(review.job.id)
    }

    internal fun acknowledgeAgent(review: RestartReview, projects: List<com.legion.orion.rebuild.workspace.Project>,
                                  terminalId: String? = null) = synchronized(store) {
        if (!review.agentReady(store.snapshot(), projects, terminalId)) return@synchronized
        if (review.job.state == OrionJobState.Interrupted) acknowledge(review.job.id)
        else markSeen(review.job.id)
    }

    fun acknowledge(id: String) = synchronized(store) {
        val job = job(id) ?: return@synchronized
        if (job.state != OrionJobState.Interrupted) return@synchronized
        store.change { s ->
            val next = s.replace(job.copy(seen = true))
            next.copy(recoveryPending = s.recoveryPending && next.jobs.any { it.state == OrionJobState.Interrupted && !it.seen })
        }
    }

    private fun job(id: String): ShellJob? = store.snapshot().jobs.find { it.id == id }
}

private fun ShellState.replace(job: ShellJob): ShellState =
    copy(jobs = jobs.map { if (it.id == job.id) job else it })
