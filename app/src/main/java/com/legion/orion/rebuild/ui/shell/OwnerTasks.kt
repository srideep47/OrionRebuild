package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Handles are local to one grant. Never look up an arbitrary window or transcript supplied by a model. */
internal class OwnerTasks(private val store: ShellStore, private val model: WorkspaceViewModel) {
    private data class Task(val job: String, val window: String, val kind: JobKind, val prompt: String?)
    private val tasks = linkedMapOf<String, Task>()
    private val revision = MutableStateFlow(0)
    private var sequence = 0
    private val told = mutableSetOf<String>()

    /** Orion already received this outcome as an answer, so it is not news. */
    fun told(job: String) = job in told

    // Combine the authoritative job stream with handle registration. No polling or socket traffic.
    val progress = store.state.combine(revision) { state, _ ->
        val jobs = tasks.values.mapNotNull { current(it, state) }
        val running = jobs.count { it.active }
        val waiting = jobs.count { it.input != null }
        when {
            waiting > 0 -> "$waiting need input"
            running == 1 -> "1 task running"
            running > 1 -> "$running tasks running"
            else -> ""
        }
    }.distinctUntilChanged()

    fun track(job: ShellJob, prompt: String? = null): String {
        val key = "t" + ++sequence
        if (tasks.size >= 64) tasks.remove(tasks.keys.first())
        tasks[key] = Task(job.id, job.windowId, job.kind, prompt)
        revision.value++
        return key
    }

    private fun current(task: Task, state: ShellState = store.state.value) =
        state.jobs.singleOrNull { it.id == task.job && it.windowId == task.window && it.kind == task.kind }

    fun list() = JSONArray(tasks.entries.toList().takeLast(16).map { (id, task) ->
        JSONObject().put("task", id).put("kind", task.kind.name)
            .put("state", current(task)?.state?.name ?: "unavailable")
    })

    fun followTarget(id: String): ShellWindow? {
        val task = tasks[id]?.takeIf { it.kind == JobKind.Agent } ?: return null
        val state = store.state.value
        if (current(task, state)?.active != false || state.jobs.firstOrNull { it.windowId == task.window }?.id != task.job)
            return null
        val window = state.windows.firstOrNull { it.open && it.id == task.window && it.ui["view"] == "chat" } ?: return null
        val frame = model.chat(window.id)?.state?.value ?: return null
        if (!frame.connected || frame.working || frame.ended || frame.configuring ||
            frame.items.filterIsInstance<UserMessage>().lastOrNull()?.text?.trim() != task.prompt?.trim()) return null
        return window
    }

    fun stop(id: String): Boolean {
        val task = tasks[id] ?: return false
        return current(task)?.active == true && store.jobs.stop(task.job)
    }

    suspend fun result(id: String, wait: Long, valid: () -> Boolean): JSONObject {
        val task = tasks[id] ?: return liveDenied("Unknown task. Check job_status.")
        if (wait > 0) withTimeoutOrNull(wait) {
            store.state.first { state ->
                val j = current(task, state)
                j == null || !j.active || j.input != null || !valid()
            }
        }
        if (!valid()) return liveDenied("Control ended")
        val job = current(task) ?: return liveDenied("Task unavailable")
        val message = when {
            job.input != null -> "Needs your input in Activity"
            job.active -> "Running. Check result with $id."
            else -> job.state.name
        }
        val result = JSONObject().put("ok", true).put("message", message).put("task", id)
            .put("state", job.state.name).put("active", job.active).put("needsInput", job.input != null)
        if (!job.active) {
            val text = if (task.kind == JobKind.Agent) {
                // A later human turn must never be forwarded, even if it reused the same chat.
                val items = model.chat(task.window)?.state?.value?.items.orEmpty()
                val prompt = items.filterIsInstance<UserMessage>().lastOrNull()
                if (prompt != null && prompt.text.trim() == task.prompt?.trim() &&
                    store.state.value.jobs.firstOrNull { it.windowId == task.window }?.id == job.id)
                    items.dropWhile { it !== prompt }.filterIsInstance<AgentText>().lastOrNull { !it.thought }?.text
                else null
            } else withContext(Dispatchers.IO) { model.jobLog(job) }
            if (!valid()) return liveDenied("Control ended")
            told += job.id
            result.put("success", job.state == OrionJobState.Finished && job.summary != "Stopped")
            if (text != null) result.put("output", ownerExcerpt(text))
            else result.put("outputUnavailable", true)
        }
        return result
    }
}

private val sensitiveLine = Regex(
    """(?i)(password|passphrase|secret|token|api[_ -]?key|authorization|cookie:|ORION_HOST_|BEGIN .*PRIVATE KEY|[a-z]+://\S+:\S+@|(?:sk-|ghp_|AIza|AQ\.)[A-Za-z0-9_-]{16,})"""
)
internal fun ownerExcerpt(text: String): String {
    if ("PRIVATE KEY" in text) return "[Private output withheld]"
    return text.lineSequence().joinToString("\n") { if (sensitiveLine.containsMatchIn(it)) "[Redacted]" else it }.takeLast(4000)
}
