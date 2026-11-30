package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

class JobRegistry internal constructor(private val store: ShellStore) {
    // Handles belong to this process only. A restored ID must never signal a recycled Linux PID.
    private val stops = mutableMapOf<String, () -> Unit>()
    private val responders = mutableMapOf<String, (String) -> Boolean>()

    fun start(windowId: String, kind: JobKind, title: String, summary: String = "",
              details: Map<String, String> = emptyMap(), onStop: () -> Unit): String = synchronized(store) {
        val window = requireNotNull(store.snapshot().windows.find { it.id == windowId }) { "The originating window was closed." }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val job = ShellJob(id, windowId, window.projectId, kind, title, summary, OrionJobState.Running, now, now, details.toMap())
        stops[id] = onStop
        try {
            store.change { s -> s.updateWindow(windowId) {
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
        if (job.active && job.summary != summary) {
            store.change(viewOnly = true) { it.replace(job.copy(summary = summary, updatedAt = System.currentTimeMillis())) }
        }
    }

    fun stop(id: String): Boolean {
        val cancel = synchronized(store) {
            val job = job(id) ?: return false
            val callback = stops[id] ?: return false
            if (!job.active || job.stopRequested) return false
            store.change { it.replace(job.copy(stopRequested = true, updatedAt = System.currentTimeMillis())) }
            callback
        }
        try {
            cancel()
        } catch (error: Exception) {
            synchronized(store) {
                val job = job(id)
                if (job != null && job.active) store.change {
                    it.replace(job.copy(stopRequested = false, summary = error.message ?: "Could not stop the process."))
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
        val result = job.copy(state = state, summary = message, seen = false, stopRequested = false,
            input = null, requestId = null, updatedAt = System.currentTimeMillis())
        store.change { it.replace(result) }
        stops.remove(id)
        responders.remove(id)
        store.alerts.update(result)
        if (state == OrionJobState.Finished) store.alerts.finished(store.snapshot())
    }

    fun fail(id: String, summary: String) = finish(id, 1, summary)

    /** A provider must explicitly report a live request and provide a real response handler. */
    fun awaitInput(id: String, type: JobInput, summary: String, onResponse: (String) -> Boolean) = synchronized(store) {
        val job = job(id) ?: return@synchronized
        if (!job.active || job.stopRequested) return@synchronized
        val waiting = job.copy(state = OrionJobState.NeedsYou, input = type, seen = false,
            summary = summary, requestId = UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())
        store.change { it.replace(waiting) }
        responders[id] = onResponse
        store.alerts.update(waiting)
    }

    fun respond(id: String, value: String): Boolean = respond(id, value, null)

    internal fun respond(id: String, value: String, expectedRequest: String?): Boolean {
        val (request, handler) = synchronized(store) {
            val job = job(id) ?: return false
            if (job.state != OrionJobState.NeedsYou || job.stopRequested || value.isBlank()) return false
            if (expectedRequest != null && job.requestId != expectedRequest) return false
            if (job.input == JobInput.Approval && value !in listOf("allow", "deny")) return false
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
