package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/*
 * Orion's native agent chat, driven over the Agent Client Protocol (ACP): JSON-RPC 2.0, one message per
 * line on the agent's stdin and stdout. The agent streams its reply, tool calls and plan as
 * `session/update` notifications and asks for permission with `session/request_permission`. The same
 * client works for any agent that speaks ACP (Antigravity `agy acp`, Gemini CLI, and adapters for others).
 */

internal sealed interface ChatItem { val key: String }
internal data class UserMessage(override val key: String, val text: String, val queued: Boolean = false) : ChatItem
internal data class AgentText(override val key: String, val text: String, val thought: Boolean) : ChatItem
internal data class ToolItem(override val key: String, val title: String, val kind: String, val status: String,
                             val detail: String = "", val added: Int = 0, val removed: Int = 0) : ChatItem
internal data class PlanItem(override val key: String, val entries: List<Pair<String, String>>) : ChatItem
internal data class PermissionOption(val id: String, val name: String, val kind: String)
internal data class PermissionItem(override val key: String, val title: String, val options: List<PermissionOption>,
                                   val chosen: String? = null, val detail: String = "") : ChatItem
internal data class ChatNotice(override val key: String, val text: String, val error: Boolean) : ChatItem

internal data class AgentChatState(
    val agent: Agent,
    val items: List<ChatItem> = emptyList(),
    val connected: Boolean = false,
    val working: Boolean = false,
    val ended: Boolean = false,
    val model: String? = null,
    val effort: String? = null,
) {
    fun startTurn(message: UserMessage): AgentChatState {
        // The preceding reply can stream below a queued bubble before its turn starts.
        val transcript = if (message.queued) items.filterNot { it.key == message.key } else items
        return copy(working = true, items = transcript + message.copy(queued = false))
    }

    fun turnSummary(messageKey: String, cancelled: Boolean, failure: String?): String {
        if (cancelled) return "Stopped"
        if (failure != null) return failure
        return items.asReversed().takeWhile { it.key != messageKey }.filterIsInstance<AgentText>()
            .firstOrNull { !it.thought }?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }
            ?.trim()?.take(160) ?: "Replied"
    }
}

/** Model and effort used while testing. The model is matched by name against what the agent offers. */
internal const val PREFERRED_MODEL = "hydrogen"
internal const val PREFERRED_EFFORT = "low"

internal interface NativeAgentChat {
    val state: StateFlow<AgentChatState>
    fun start(): Job
    fun send(text: String)
    fun choose(itemKey: String, optionId: String)
    fun cancel()
    fun close()
}

internal interface ChatEvents {
    fun turnStarted(summary: String)
    fun turnEnded(summary: String, failed: Boolean)
    fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit)
    fun permissionSettled()
}

internal class AcpChat(
    val agent: Agent,
    private val scope: CoroutineScope,
    private val workspace: String,
    private val launch: suspend (List<String>) -> Process,
    /** Called when a turn starts, needs a decision, or ends, so the shell can show it as a job. */
    private val events: ChatEvents,
) : NativeAgentChat {
    private val _state = MutableStateFlow(AgentChatState(agent))
    override val state: StateFlow<AgentChatState> = _state.asStateFlow()

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var sessionId: String? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val queue = ArrayDeque<String>()
    private var keys = 0
    private val stderr = StringBuilder()

    override fun start() = scope.launch(Dispatchers.IO) {
        try {
            withTimeout(90_000) { connect(requireNotNull(agent.acpCommand)) }
        } catch (error: Exception) {
            process?.destroy()
            notice(error.message ?: "${agent.label} could not start.", error = true)
            _state.update { it.copy(connected = false, ended = true, working = false) }
        }
    }

    private suspend fun connect(command: List<String>) {
        val child = launch(command)
        process = child
        writer = child.outputStream.bufferedWriter()
        stderr.setLength(0)
        Thread({ child.errorStream.bufferedReader().forEachLine { synchronized(stderr) { stderr.appendLine(it); if (stderr.length > 8000) stderr.delete(0, 4000) } } },
            "acp-stderr").apply { isDaemon = true }.start()
        Thread({ readLoop(child) }, "acp-reader").apply { isDaemon = true }.start()
        val init = request("initialize", JSONObject()
                    .put("protocolVersion", 1)
                    .put("clientCapabilities", JSONObject()
                        .put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false))
                        .put("terminal", false))
                    .put("clientInfo", JSONObject().put("name", "Orion").put("version", "0.1.0")))
        init.optJSONObject("error")?.let { error(errorText(it)) }
        val created = request("session/new", JSONObject().put("cwd", workspace).put("mcpServers", JSONArray()))
        created.optJSONObject("error")?.let { error(errorText(it)) }
        val result = created.getJSONObject("result")
        sessionId = result.getString("sessionId")
        val options = result.optJSONArray("configOptions")
        if (options != null && options.objects().any { it.optString("category") == "model" }) {
            var confirmed: JSONArray = options
            val preferences = if (agent == Agent.Antigravity) listOf("model" to PREFERRED_MODEL, "thought_level" to PREFERRED_EFFORT) else emptyList()
            for ((category, preferred) in preferences) {
                val option = confirmed.objects().firstOrNull { it.optString("category") == category } ?: continue
                val choice = choices(option).firstOrNull {
                    it.optString("value").contains(preferred, true) || it.optString("name").equals(preferred, true)
                } ?: continue
                val value = choice.getString("value")
                if (value == option.optString("currentValue")) continue
                val response = request("session/set_config_option", JSONObject().put("sessionId", sessionId)
                    .put("configId", option.getString("id")).put("value", value))
                response.optJSONObject("error")?.let { notice(errorText(it), error = true) }
                response.optJSONObject("result")?.optJSONArray("configOptions")?.let { confirmed = it }
            }
            showConfig(confirmed)
        } else {
            chooseModel(result.optJSONObject("models"))
        }
        _state.update { it.copy(connected = true) }
        drainQueue()
    }

    private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun choices(option: JSONObject) = option.optJSONArray("options")?.objects().orEmpty()
        .flatMap { it.optJSONArray("options")?.objects() ?: listOf(it) }

    private fun showConfig(options: JSONArray) {
        fun label(category: String): String? {
            val option = options.objects().firstOrNull { it.optString("category") == category } ?: return null
            val value = option.optString("currentValue").takeIf(String::isNotBlank) ?: return null
            return choices(option).find { it.optString("value") == value }?.optString("name", value) ?: value
        }
        _state.update { it.copy(model = label("model") ?: it.model, effort = label("thought_level") ?: it.effort) }
    }

    /** ACP lists the agent's models on session/new. Pick the preferred one when it is offered. */
    private suspend fun chooseModel(models: JSONObject?) {
        models ?: return
        val available = models.optJSONArray("availableModels") ?: JSONArray()
        val current = models.optString("currentModelId").ifBlank { null }
        val catalog = available.objects()
        var name = catalog.find { it.optString("modelId") == current }?.optString("name") ?: current
        val matches = if (agent == Agent.Antigravity) catalog.filter {
            it.optString("modelId").contains(PREFERRED_MODEL, true) || it.optString("name").contains(PREFERRED_MODEL, true)
        } else emptyList()
        val target = matches.firstOrNull { it.optString("modelId").endsWith("-low", true) || it.optString("name").endsWith("(Low)", true) }
            ?: matches.firstOrNull { it.optString("modelId") == current } ?: matches.firstOrNull()
        if (target != null && target.optString("modelId") != current) {
            val set = request("session/set_model", JSONObject().put("sessionId", sessionId).put("modelId", target.getString("modelId")))
            if (!set.has("error")) name = target.optString("name", target.getString("modelId"))
        }
        _state.update { it.copy(model = name) }
    }

    /** Sends a message, or queues it while the agent is still working on the previous one. */
    @Synchronized override fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _state.value.ended) return
        if (_state.value.working || !_state.value.connected) {
            queue.addLast(message)
            add(UserMessage(key(), message, queued = true))
            return
        }
        prompt(message)
    }

    private fun prompt(message: String, item: UserMessage? = null) {
        val id = sessionId ?: return
        val userMessage = item ?: UserMessage(key(), message)
        _state.update { it.startTurn(userMessage) }
        events.turnStarted(message.lineSequence().first().take(120))
        scope.launch(Dispatchers.IO) {
            val response = request("session/prompt", JSONObject().put("sessionId", id)
                .put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", message))))
            val error = response.optJSONObject("error")
            if (error != null) notice(errorText(error), error = true)
            val stop = response.optJSONObject("result")?.optString("stopReason").orEmpty()
            if (stop == "refusal") notice("${agent.label} declined this request.", error = true)
            synchronized(this@AcpChat) {
                val cancelled = stop == "cancelled"
                val summary = _state.value.turnSummary(userMessage.key, cancelled, error?.let(::errorText))
                if (cancelled) notice("Stopped", error = false)
                events.turnEnded(summary, failed = error != null)
                _state.update { it.copy(working = false) }
                drainQueue()
            }
        }
    }

    @Synchronized private fun drainQueue() {
        if (_state.value.working || _state.value.ended) return
        val next = queue.removeFirstOrNull() ?: return
        val item = _state.value.items.filterIsInstance<UserMessage>().firstOrNull { it.queued && it.text == next }
        prompt(next, item)
    }

    /** Stops the current turn. The conversation stays open. */
    @Synchronized override fun cancel() {
        val id = sessionId ?: return
        if (!_state.value.working) return
        queue.clear()
        _state.update { s -> s.copy(items = s.items.filterNot { it is UserMessage && it.queued }) }
        notify("session/cancel", JSONObject().put("sessionId", id))
        permissionReplies.keys.toList().forEach { choose(it, CANCELLED) }
    }

    override fun close() {
        process?.destroy()
        pending.values.forEach { it.cancel() }
    }

    @Synchronized override fun choose(itemKey: String, optionId: String) {
        val item = _state.value.items.firstOrNull { it.key == itemKey } as? PermissionItem ?: return
        if (item.chosen != null) return
        if (optionId != CANCELLED && item.options.none { it.id == optionId }) return
        val respond = permissionReplies.remove(itemKey) ?: return
        replace(item.copy(chosen = optionId))
        respond(optionId)
        events.permissionSettled()
    }

    private val permissionReplies = ConcurrentHashMap<String, (String) -> Unit>()

    // -- protocol ------------------------------------------------------------------------------------

    private fun readLoop(child: Process) {
        child.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                val message = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val method = message.optString("method")
                when {
                    method.isEmpty() -> pending.remove(message.optInt("id"))?.complete(message)
                    message.has("id") -> handleRequest(message.get("id"), method, message.optJSONObject("params") ?: JSONObject())
                    else -> handleNotification(method, message.optJSONObject("params") ?: JSONObject())
                }
            }
        }
        val code = runCatching { child.waitFor() }.getOrDefault(-1)
        if (child === process) {
            pending.values.forEach { it.complete(JSONObject().put("error", JSONObject().put("message", "${agent.label} stopped."))) }
            pending.clear()
            if (_state.value.connected) {
                notice("${agent.label} stopped (status $code). ${stderrTail()}".trim(), error = true)
                _state.update { it.copy(ended = true, working = false) }
            }
        }
    }

    private suspend fun request(method: String, params: JSONObject): JSONObject {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JSONObject>()
        pending[id] = reply
        write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
        return reply.await()
    }

    private fun notify(method: String, params: JSONObject) =
        write(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params))

    private fun reply(id: Any, result: JSONObject? = null, error: JSONObject? = null) {
        val message = JSONObject().put("jsonrpc", "2.0").put("id", id)
        if (error != null) message.put("error", error) else message.put("result", result ?: JSONObject())
        write(message)
    }

    @Synchronized private fun write(message: JSONObject) {
        val out = writer ?: return
        runCatching { out.write(message.toString()); out.write("\n"); out.flush() }
    }

    @Synchronized private fun handleRequest(id: Any, method: String, params: JSONObject) {
        if (method != "session/request_permission") {
            // Orion does not offer file or terminal access through ACP; the agent uses its own tools.
            reply(id, error = JSONObject().put("code", -32601).put("message", "Orion does not support $method"))
            return
        }
        val call = params.optJSONObject("toolCall") ?: JSONObject()
        val title = call.optString("title").ifBlank { "${agent.label} wants to use a tool" }
        val raw = params.optJSONArray("options") ?: JSONArray()
        val options = (0 until raw.length()).map { raw.getJSONObject(it) }
            .map { PermissionOption(it.optString("optionId"), it.optString("name"), it.optString("kind")) }
        val key = "permission-" + key()
        permissionReplies[key] = { optionId ->
            val outcome = if (optionId == CANCELLED) JSONObject().put("outcome", "cancelled")
                else JSONObject().put("outcome", "selected").put("optionId", optionId)
            reply(id, JSONObject().put("outcome", outcome))
        }
        val rawInput = call.optJSONObject("rawInput")
        val detail = rawInput?.optString("command").orEmpty().ifBlank { rawInput?.optString("path").orEmpty() }
        add(PermissionItem(key, title, options, detail = detail))
        fun pick(kind: String) = options.firstOrNull { it.kind == kind }?.id ?: CANCELLED
        events.needsPermission(title,
            allow = { choose(key, pick("allow_once")) },
            deny = { choose(key, pick("reject_once")) })
    }

    private fun handleNotification(method: String, params: JSONObject) {
        if (method != "session/update") return
        val update = params.optJSONObject("update") ?: return
        when (update.optString("sessionUpdate")) {
            "config_option_update" -> update.optJSONArray("configOptions")?.let(::showConfig)
            "agent_message_chunk" -> appendText(contentText(update.opt("content")), thought = false)
            "agent_thought_chunk" -> appendText(contentText(update.opt("content")), thought = true)
            "tool_call" -> upsertTool(update, created = true)
            "tool_call_update" -> upsertTool(update, created = false)
            "plan" -> {
                val raw = update.optJSONArray("entries") ?: JSONArray()
                val entries = (0 until raw.length()).map { raw.getJSONObject(it) }
                    .map { it.optString("content") to it.optString("status", "pending") }
                upsert(PlanItem("plan", entries))
            }
        }
    }

    private fun appendText(text: String, thought: Boolean) {
        if (text.isEmpty()) return
        _state.update { s ->
            val last = s.items.lastOrNull()
            if (last is AgentText && last.thought == thought) s.copy(items = s.items.dropLast(1) + last.copy(text = last.text + text))
            else s.copy(items = s.items + AgentText("text-" + key(), text, thought))
        }
    }

    private fun upsertTool(update: JSONObject, created: Boolean) {
        val id = "tool-" + update.optString("toolCallId")
        val existing = _state.value.items.firstOrNull { it.key == id } as? ToolItem
        if (existing == null && !created && !update.has("title")) return
        var added = existing?.added ?: 0
        var removed = existing?.removed ?: 0
        var detail = existing?.detail.orEmpty()
        update.optJSONArray("locations")?.optJSONObject(0)?.optString("path")?.takeIf(String::isNotBlank)?.let { detail = it.substringAfter("$workspace/") }
        update.optJSONArray("content")?.let { content ->
            for (i in 0 until content.length()) {
                val part = content.optJSONObject(i) ?: continue
                if (part.optString("type") == "diff") {
                    val old = part.optString("oldText").lines().toSet()
                    val new = part.optString("newText").lines()
                    added = new.count { it !in old }
                    removed = (old - new.toSet()).size
                    part.optString("path").takeIf(String::isNotBlank)?.let { detail = it.substringAfter("$workspace/") }
                }
            }
        }
        val item = ToolItem(id,
            title = update.optString("title").ifBlank { existing?.title ?: "Tool" },
            kind = update.optString("kind").ifBlank { existing?.kind ?: "other" },
            status = update.optString("status").ifBlank { existing?.status ?: "pending" },
            detail = detail, added = added, removed = removed)
        upsert(item)
    }

    private fun contentText(content: Any?): String = when (content) {
        is JSONObject -> if (content.optString("type") == "text") content.optString("text") else ""
        is JSONArray -> (0 until content.length()).joinToString("") { contentText(content.opt(it)) }
        else -> ""
    }

    private fun errorText(error: JSONObject): String {
        val message = error.optString("message").ifBlank { "Request failed" }
        val data = error.opt("data")?.toString()?.takeIf { it.isNotBlank() && it != "null" }
        return if (data != null && message.length < 80) "$message: ${data.take(200)}" else message
    }

    private fun stderrTail() = synchronized(stderr) {
        stderr.lines().map(String::trim).filter(String::isNotEmpty).takeLast(3).joinToString(" ").take(300)
    }

    private fun notice(text: String, error: Boolean) = add(ChatNotice("notice-" + key(), text, error))
    private fun add(item: ChatItem) = _state.update { it.copy(items = it.items + item) }
    private fun upsert(item: ChatItem) = _state.update { s ->
        if (s.items.any { it.key == item.key }) s.copy(items = s.items.map { if (it.key == item.key) item else it })
        else s.copy(items = s.items + item)
    }
    private fun replace(item: ChatItem) = upsert(item)
    @Synchronized private fun key() = (keys++).toString()

    private companion object { const val CANCELLED = "\u0000cancelled" }
}
