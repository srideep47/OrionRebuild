package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal const val CUSTOM_TURN = "customTurn"

internal fun com.legion.orion.rebuild.shell.ShellState.interruptedCustomTurns(id: String): List<String> =
    jobs.asSequence().filter {
        it.windowId == id && it.kind == com.legion.orion.rebuild.shell.JobKind.Agent &&
            it.state == com.legion.orion.rebuild.ui.theme.OrionJobState.Interrupted &&
            it.details["provider"] == "Orion"
    }.mapNotNull { it.details[CUSTOM_TURN] }.distinct().toList()

internal data class ModelStop(val turn: String, val call: ModelCall?) {
    fun jobId(window: String, jobs: List<com.legion.orion.rebuild.shell.ShellJob>): String? =
        jobs.singleOrNull {
            it.windowId == window && it.active && !it.stopRequested &&
                it.kind == com.legion.orion.rebuild.shell.JobKind.Agent &&
                it.details["provider"] == "Orion" && it.details[CUSTOM_TURN] == turn
        }?.id
}

internal data class ModelSessionState(
    val items: List<ChatItem> = emptyList(),
    val partial: String = "",
    val pending: ModelCall? = null,
    val busy: Boolean = false,
    val loaded: Boolean = false,
    val savePending: Boolean = false,
    val error: String? = null,
    val retryPrompt: String? = null,
    val turnId: String? = null,
    val partialKey: String? = null,
) {
    val stopTarget get() = turnId?.let { ModelStop(it, pending) }
}

/** One local thread, scoped to its exact project, endpoint and model. Persist completed turns only. */
internal class CustomModelSession(
    val key: String,
    private val history: AgentTranscriptStore,
    private val tools: OrionWorkspaceTools?,
    private val workspaceChanges: Flow<Boolean>? = null,
    private val workspaceCurrent: () -> Boolean = { true },
) {
    private val mutable = MutableStateFlow(ModelSessionState())
    val state = mutable.asStateFlow()
    private class Decision(val call: ModelCall, val response: CompletableDeferred<Boolean>)
    @Volatile private var decision: Decision? = null

    private fun requireWorkspace() {
        check(workspaceCurrent()) { "Workspace changed. Review the original conversation before retrying." }
    }

    fun promptRestored(prompt: String) {
        mutable.update { if (it.retryPrompt == prompt) it.copy(retryPrompt = null) else it }
    }

    suspend fun restore() {
        if (state.value.loaded) return
        try {
            val saved = withContext(Dispatchers.IO) { history.read(key) }
            mutable.update { if (it.loaded) it else it.copy(loaded = true, items = saved, error = null) }
        } catch (e: TranscriptUnavailable) {
            mutable.update { if (it.loaded) it else it.copy(error = e.message) }
        }
    }

    /** A completed turn must never replay tools or contact the provider to retry a disk write. */
    suspend fun retrySave() {
        val current = state.value
        if (!current.savePending || current.busy) return
        if (!mutable.compareAndSet(current, current.copy(busy = true, error = null))) return
        withContext(NonCancellable) {
            mutable.value = try {
                withContext(Dispatchers.IO) { history.save(key, current.items) }
                current.copy(savePending = false, error = null)
            } catch (_: Exception) {
                current.copy(error = "Reply kept in memory. Retry saving before closing this conversation.")
            }
        }
    }

    fun acceptsStop(target: ModelStop): Boolean {
        if (target != state.value.stopTarget) return false
        val active = decision
        return if (target.call == null) active == null
            else active != null && active.call === target.call && !active.response.isCompleted
    }

    fun respond(call: ModelCall, approved: Boolean) {
        val active = decision ?: return
        if (call === active.call && call === state.value.pending) active.response.complete(approved)
    }

    private suspend fun execute(call: ModelCall, onReview: (() -> () -> Unit)?, timeoutMs: Long): String {
        val operations = requireNotNull(tools) { "Tools are disabled for this conversation." }
        val params = JSONObject(call.arguments)
        val response = CompletableDeferred<Boolean>()
        requireWorkspace()
        val finishReview = onReview?.invoke()
        decision = Decision(call, response)
        mutable.update { it.copy(pending = call) }
        val allowed = try {
            withTimeoutOrNull(timeoutMs) {
                val watch = workspaceChanges?.let { changes ->
                    launch {
                        changes.first { valid -> !valid }
                        response.completeExceptionally(IllegalStateException(
                            "Workspace changed. Review the original conversation before retrying."))
                    }
                }
                try { response.await() } finally { watch?.cancel() }
            } == true
        } finally {
            decision = null
            mutable.update { it.copy(pending = null) }
            finishReview?.invoke()
        }
        currentCoroutineContext().ensureActive()
        requireWorkspace()
        if (!allowed) return "The user did not authorize this tool."
        return if (call.name == OrionWorkspaceTools.EXECUTE) {
            val result = operations.execute(operations.arguments(params))
            "Exit " + result.exitCode + "\n" + result.output
        } else withContext(Dispatchers.IO) {
            ensureActive()
            requireWorkspace()
            operations.fileOperation(call.name, params, writable = true)
        }
    }

    suspend fun turn(config: CustomAgentConfig, prompt: String, enableTools: Boolean,
                     turnId: String = UUID.randomUUID().toString(), timeoutMs: Long = 5 * 60_000L,
                     beforeRequest: suspend () -> Unit = {},
                     onReview: (() -> () -> Unit)? = null) {
        val prior = state.value
        check(prior.loaded && !prior.busy && !prior.savePending && prompt.isNotBlank() && prompt.length <= 32_000)
        val question = UserMessage(turnId, prompt)
        val items = prior.items.takeLast(39) + question
        check(mutable.compareAndSet(prior, ModelSessionState(items, busy = true, loaded = true, turnId = turnId)))
        try {
            beforeRequest()
            val messages = JSONArray()
            for (item in items) {
                val text = item.messageText() ?: continue
                messages.put(JSONObject().put("role", if (item is UserMessage) "user" else "assistant").put("content", text))
            }
            repeat(6) {
                currentCoroutineContext().ensureActive()
                if (enableTools) requireWorkspace()
                val replyKey = UUID.randomUUID().toString()
                val result = CustomModelClient.request(config, messages, tools != null && enableTools) { text ->
                    mutable.update { it.copy(partial = text, partialKey = replyKey) }
                }
                if (result.calls.isEmpty()) {
                    val complete = items + AgentText(replyKey, result.text, false)
                    mutable.value = ModelSessionState(items = complete, loaded = true, savePending = true)
                    retrySave()
                    return
                }
                check(enableTools && tools != null) { "The model requested disabled workspace tools." }
                val calls = JSONArray()
                result.calls.forEach { call ->
                    val function = JSONObject().put("name", call.name).put("arguments", call.arguments)
                    calls.put(JSONObject().put("id", call.id).put("type", "function").put("function", function))
                }
                messages.put(JSONObject().put("role", "assistant").put("content", result.text).put("tool_calls", calls))
                for (call in result.calls) {
                    val response = execute(call, onReview, timeoutMs)
                    messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id)
                        .put("content", response.take(32_000)))
                }
                mutable.update { it.copy(partial = "", partialKey = null) }
            }
            error("Tool round limit reached. Review the project before continuing.")
        } catch (e: CancellationException) {
            mutable.value = prior.copy(error = "Stopped. Completed tool actions remain in the project.", retryPrompt = prompt)
            throw e
        } catch (e: Exception) {
            val message = if (e is IllegalStateException) e.message else "Could not complete the model request. Check the connection and settings."
            mutable.value = prior.copy(error = message, retryPrompt = prompt)
            throw IllegalStateException(message)
        }
    }
}
