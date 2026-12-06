package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.IOException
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

internal fun ArrayDeque<UserMessage>.editQueuedMessage(key: String, text: String): UserMessage? {
    val index = indexOfFirst { it.key == key }
    val value = text.trim()
    if (index < 0 || value.isEmpty()) return null
    return this[index].copy(text = value).also { this[index] = it }
}

internal fun ArrayDeque<UserMessage>.moveQueuedMessageFirst(key: String): Boolean {
    val index = indexOfFirst { it.key == key }
    if (index < 0) return false
    addFirst(removeAt(index))
    return true
}
internal data class AgentText(override val key: String, val text: String, val thought: Boolean) : ChatItem
internal data class ToolFileChange(
    val path: String,
    val changeKind: String = "update",
    val diff: String = "",
    val added: Int = 0,
    val removed: Int = 0,
)
internal data class ToolItem(
    override val key: String,
    val title: String,
    val kind: String,
    val status: String,
    val detail: String = "",
    val added: Int = 0,
    val removed: Int = 0,
    val diff: String = "",
    val output: String = "",
    val files: List<ToolFileChange> = emptyList(),
) : ChatItem
internal data class PlanItem(override val key: String, val entries: List<Pair<String, String>>) : ChatItem
internal data class PermissionOption(val id: String, val name: String, val kind: String)
internal data class PermissionItem(override val key: String, val title: String, val options: List<PermissionOption>,
                                   val chosen: String? = null, val detail: String = "") : ChatItem
internal data class ChatNotice(override val key: String, val text: String, val error: Boolean) : ChatItem
internal data class ChatChoice(val value: String, val label: String, val description: String = "")
internal data class ChatSetting(
    val id: String,
    val label: String,
    val category: String,
    val current: String?,
    val choices: List<ChatChoice>,
    val description: String = "",
) {
    val currentLabel: String? get() = choices.firstOrNull { it.value == current }?.label ?: current
}

internal data class ChatCommand(val name: String, val description: String)

internal data class AgentChatState(
    val agent: Agent,
    val items: List<ChatItem> = emptyList(),
    val connected: Boolean = false,
    val working: Boolean = false,
    val ended: Boolean = false,
    val model: String? = null,
    val effort: String? = null,
    val settings: List<ChatSetting> = emptyList(),
    val commands: List<ChatCommand> = emptyList(),
    val configuring: Boolean = false,
    val mcpServers: List<String> = emptyList(),
    val tools: List<String> = emptyList(),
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
    fun editQueued(key: String, text: String): Boolean
    fun sendNow(key: String)
    fun choose(itemKey: String, optionId: String)
    fun cancel()
    fun close()
    fun setOption(id: String, value: String) {}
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

    private val processLock = Any()
    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false
    private var sessionId: String? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val queue = ArrayDeque<UserMessage>()
    private var keys = 0
    private val stderr = StringBuilder()
    @Volatile private var autoApprovePermissions = false

    private fun withBypassSetting(settings: List<ChatSetting>): List<ChatSetting> {
        val clean = settings.filterNot { it.id == BYPASS_SETTING_ID }
        val category = if (clean.any { it.category == "mode" }) "permission_bypass" else "mode"
        val bypass = ChatSetting(
            id = BYPASS_SETTING_ID,
            label = if (category == "mode") "Permission mode" else "Auto-approve permissions",
            category = category,
            current = if (autoApprovePermissions) "bypass" else "ask",
            choices = listOf(
                ChatChoice("ask", "Ask when needed", "Prompt before shell commands, file writes, or elevated tools."),
                ChatChoice("bypass", "Bypass permissions", "Full access: auto-approve tool permission requests without asking."),
            ),
        )
        return clean + bypass
    }

    override fun start() = scope.launch(Dispatchers.IO) {
        try {
            withTimeout(90_000) { connect(requireNotNull(agent.acpCommand)) }
        } catch (error: Exception) {
            detachProcess()?.destroy()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (closed) return@launch
            val message = if (error is TimeoutCancellationException) "${agent.label} did not respond while connecting."
                else error.message ?: "${agent.label} could not start."
            notice(message, error = true)
            _state.update { it.copy(connected = false, ended = true, working = false) }
        }
    }

    private suspend fun connect(command: List<String>) {
        val child = launch(command)
        val attached = synchronized(processLock) {
            if (closed) false else {
                writer = child.outputStream.bufferedWriter()
                process = child
                true
            }
        }
        if (!attached) {
            child.destroy()
            return
        }
        Thread({ readDiagnostics(child) }, "acp-stderr").apply { isDaemon = true }.start()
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
        if (options != null && options.length() > 0) {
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
            if (confirmed.objects().none { it.optString("category") == "model" }) chooseModel(result.optJSONObject("models"))
            if (confirmed.objects().none { it.optString("category") == "mode" }) result.optJSONObject("modes")?.let(::showLegacyModes)
            showConfig(confirmed)
        } else {
            chooseModel(result.optJSONObject("models"))
            result.optJSONObject("modes")?.let(::showLegacyModes)
        }
        synchronized(processLock) {
            if (process !== child) throw IOException("${agent.label} stopped while connecting.")
            _state.update { it.copy(connected = true, settings = withBypassSetting(it.settings)) }
        }
        drainQueue()
    }

    private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun choices(option: JSONObject) = option.optJSONArray("options")?.objects().orEmpty()
        .flatMap { it.optJSONArray("options")?.objects() ?: listOf(it) }

    private fun showConfig(options: JSONArray) {
        val settings = options.objects().mapNotNull { option ->
            val id = option.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val values = choices(option).mapNotNull value@{ choice ->
                val value = choice.optString("value").takeIf(String::isNotBlank) ?: return@value null
                ChatChoice(value, choice.optString("name", value), choice.optString("description"))
            }
            if (values.isEmpty()) null else ChatSetting(id, option.optString("name", id), option.optString("category"),
                option.optString("currentValue").takeIf(String::isNotBlank), values, option.optString("description"))
        }
        _state.update { state ->
            val model = settings.firstOrNull { it.category == "model" }?.currentLabel
            val effort = settings.firstOrNull { it.category == "thought_level" }?.currentLabel
            val legacy = state.settings.filter { old ->
                old.id.startsWith("legacy-") && settings.none { it.category == old.category }
            }
            state.copy(settings = withBypassSetting(settings + legacy), model = model ?: state.model, effort = effort ?: state.effort)
        }
    }

    /** ACP lists the agent's models on session/new. Pick the preferred one when it is offered. */
    private suspend fun chooseModel(models: JSONObject?) {
        models ?: return
        val available = models.optJSONArray("availableModels") ?: JSONArray()
        val current = models.optString("currentModelId").ifBlank { null }
        val catalog = available.objects()
        var selected = current
        val matches = if (agent == Agent.Antigravity) catalog.filter {
            it.optString("modelId").contains(PREFERRED_MODEL, true) || it.optString("name").contains(PREFERRED_MODEL, true)
        } else emptyList()
        val target = matches.firstOrNull { it.optString("modelId").endsWith("-low", true) || it.optString("name").endsWith("(Low)", true) }
            ?: matches.firstOrNull { it.optString("modelId") == current } ?: matches.firstOrNull()
        if (target != null && target.optString("modelId") != current) {
            val set = request("session/set_model", JSONObject().put("sessionId", sessionId).put("modelId", target.getString("modelId")))
            if (!set.has("error")) selected = target.getString("modelId")
        }
        showLegacyOption("legacy-model", "Model", "model", selected, catalog, "modelId")
    }

    private fun showLegacyModes(modes: JSONObject) {
        showLegacyOption("legacy-mode", "Mode", "mode", modes.optString("currentModeId"),
            modes.optJSONArray("availableModes")?.objects().orEmpty(), "id")
    }

    private fun showLegacyOption(id: String, label: String, category: String, current: String?, catalog: List<JSONObject>, key: String) {
        val values = catalog.mapNotNull { item ->
            val value = item.optString(key).takeIf(String::isNotBlank) ?: return@mapNotNull null
            ChatChoice(value, item.optString("name", value), item.optString("description"))
        }
        if (values.isEmpty()) return
        val setting = ChatSetting(id, label, category, current?.takeIf(String::isNotBlank), values)
        _state.update { it.copy(settings = withBypassSetting(it.settings.filterNot { old -> old.id == id } + setting),
            model = if (category == "model") setting.currentLabel else it.model) }
    }

    @Synchronized override fun setOption(id: String, value: String) {
        val state = _state.value
        val setting = state.settings.firstOrNull { it.id == id } ?: return
        if (!state.connected || state.ended || state.working || state.configuring ||
            setting.current == value || setting.choices.none { it.value == value }) return
        if (id == BYPASS_SETTING_ID) {
            autoApprovePermissions = value == "bypass"
            _state.update { s -> s.copy(settings = withBypassSetting(s.settings)) }
            return
        }
        val session = sessionId ?: return
        _state.update { it.copy(configuring = true) }
        scope.launch(Dispatchers.IO) {
            val params = JSONObject().put("sessionId", session)
            val method = when (id) {
                "legacy-model" -> "session/set_model".also { params.put("modelId", value) }
                "legacy-mode" -> "session/set_mode".also { params.put("modeId", value) }
                else -> "session/set_config_option".also { params.put("configId", id).put("value", value) }
            }
            try {
                val response = withTimeout(15_000) { request(method, params) }
                val failure = response.optJSONObject("error")
                val options = response.optJSONObject("result")?.optJSONArray("configOptions")
                when {
                    failure != null -> notice(errorText(failure), error = true)
                    options != null -> showConfig(options)
                    id == "legacy-model" || id == "legacy-mode" -> _state.update { latest ->
                        val updated = setting.copy(current = value)
                        latest.copy(settings = latest.settings.map { if (it.id == id) updated else it },
                            model = if (setting.category == "model") updated.currentLabel else latest.model)
                    }
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                notice("${agent.label} did not confirm the settings change.", error = true)
            } finally {
                synchronized(this@AcpChat) {
                    _state.update { it.copy(configuring = false) }
                    drainQueue()
                }
            }
        }
    }

    /** Sends a message, or queues it while the agent is still working on the previous one. */
    @Synchronized override fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _state.value.ended) return
        if (_state.value.working || _state.value.configuring || !_state.value.connected) {
            val queued = UserMessage(key(), message, queued = true)
            queue.addLast(queued)
            add(queued)
            return
        }
        prompt(message)
    }

    @Synchronized override fun editQueued(key: String, text: String): Boolean {
        val message = queue.editQueuedMessage(key, text) ?: return false
        replace(message)
        return true
    }

    @Synchronized override fun sendNow(key: String) {
        if (!queue.moveQueuedMessageFirst(key)) return
        if (_state.value.working) interruptCurrent() else drainQueue()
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
        if (!_state.value.connected || _state.value.working || _state.value.configuring || _state.value.ended) return
        val next = queue.removeFirstOrNull() ?: return
        prompt(next.text, next)
    }

    /** Stops the current turn. The conversation stays open. */
    @Synchronized override fun cancel() {
        if (!_state.value.working) return
        queue.clear()
        _state.update { s -> s.copy(items = s.items.filterNot { it is UserMessage && it.queued }) }
        interruptCurrent()
    }

    private fun interruptCurrent() {
        val id = sessionId ?: return
        notify("session/cancel", JSONObject().put("sessionId", id))
        permissionReplies.keys.toList().forEach { choose(it, CANCELLED) }
    }

    override fun close() {
        closed = true
        detachProcess()?.destroy()
        pending.values.forEach { it.cancel() }
    }

    private fun detachProcess(expected: Process? = null): Process? = synchronized(processLock) {
        val child = process
        if (expected != null && child !== expected) return@synchronized null
        process = null
        writer = null
        child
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

    private fun readDiagnostics(child: Process) {
        try {
            child.errorStream.bufferedReader().forEachLine { line ->
                synchronized(stderr) {
                    stderr.appendLine(line.takeLast(4000))
                    if (stderr.length > 8000) stderr.delete(0, stderr.length - 4000)
                }
            }
        } catch (_: IOException) {
            // Android can interrupt a blocking read when Process.destroy() closes the pipe.
        }
    }

    private fun readLoop(child: Process) {
        val failure = try {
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
            null
        } catch (error: Exception) {
            error
        }
        if (detachProcess(child) == null) return
        val code = runCatching { child.exitValue() }.getOrNull()
        if (code == null) child.destroy()
        val status = if (code == null) "disconnected" else "stopped (status $code)"
        val reason = stderrTail().ifBlank { failure?.message.orEmpty().take(300) }
        val message = "${agent.label} $status. $reason".trim()
        val wasConnected = _state.value.connected
        _state.update { it.copy(connected = false, ended = true, working = false) }
        pending.values.forEach { it.complete(connectionError(message)) }
        if (wasConnected) {
            notice(message, error = true)
        }
    }

    private fun connectionError(message: String) = JSONObject().put("error", JSONObject().put("message", message))

    private suspend fun request(method: String, params: JSONObject): JSONObject {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JSONObject>()
        pending[id] = reply
        return try {
            val sent = write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
            if (sent || reply.isCompleted) reply.await() else connectionError("${agent.label} disconnected. ${stderrTail()}".trim())
        } finally {
            pending.remove(id, reply)
        }
    }

    private fun notify(method: String, params: JSONObject) =
        write(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params))

    private fun reply(id: Any, result: JSONObject? = null, error: JSONObject? = null) {
        val message = JSONObject().put("jsonrpc", "2.0").put("id", id)
        if (error != null) message.put("error", error) else message.put("result", result ?: JSONObject())
        write(message)
    }

    @Synchronized private fun write(message: JSONObject): Boolean {
        val out = writer ?: return false
        return runCatching { out.write(message.toString()); out.write("\n"); out.flush() }.isSuccess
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
        if (autoApprovePermissions) {
            val picked = options.firstOrNull { it.kind == "allow_always" }
                ?: options.firstOrNull { it.kind == "allow_once" }
            if (picked != null) {
                reply(id, JSONObject().put("outcome", JSONObject().put("outcome", "selected").put("optionId", picked.id)))
                return
            }
        }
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
            "current_mode_update" -> {
                val mode = update.optString("currentModeId")
                _state.update { state ->
                    state.copy(settings = state.settings.map { if (it.id == "legacy-mode") it.copy(current = mode) else it })
                }
            }
            "available_commands_update" -> _state.update { state ->
                val commands = update.optJSONArray("availableCommands")?.objects().orEmpty().mapNotNull {
                    val name = it.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                    ChatCommand(name, it.optString("description"))
                }
                state.copy(commands = commands)
            }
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
        var diff = existing?.diff.orEmpty()
        var output = existing?.output.orEmpty()
        val files = existing?.files?.toMutableList() ?: mutableListOf()

        update.optJSONArray("locations")?.let { locs ->
            val paths = mutableListOf<String>()
            for (i in 0 until locs.length()) {
                val loc = locs.optJSONObject(i) ?: continue
                val p = loc.optString("path").takeIf(String::isNotBlank)?.substringAfter("$workspace/") ?: continue
                val line = loc.optInt("line", -1)
                paths.add(if (line > 0) "$p:$line" else p)
            }
            if (paths.isNotEmpty()) detail = paths.joinToString("\n")
        }
        update.optJSONArray("content")?.let { content ->
            val outParts = mutableListOf<String>()
            for (i in 0 until content.length()) {
                val part = content.optJSONObject(i) ?: continue
                when (part.optString("type")) {
                    "diff" -> {
                        val rel = part.optString("path").takeIf(String::isNotBlank)?.substringAfter("$workspace/").orEmpty()
                        val (patch, addN, remN) = summarizeTextDiff(part.optString("oldText"), part.optString("newText"))
                        if (rel.isNotEmpty()) {
                            detail = rel
                            files.removeAll { it.path == rel }
                            files.add(ToolFileChange(rel, "update", patch, addN, remN))
                        }
                        if (patch.isNotBlank()) diff = patch
                        added = files.sumOf { it.added }.takeIf { files.isNotEmpty() } ?: addN
                        removed = files.sumOf { it.removed }.takeIf { files.isNotEmpty() } ?: remN
                    }
                    "content" -> contentText(part.opt("content")).takeIf(String::isNotBlank)?.let(outParts::add)
                    "text" -> part.optString("text").takeIf(String::isNotBlank)?.let(outParts::add)
                }
            }
            if (outParts.isNotEmpty()) output = outParts.joinToString("\n").take(6_000)
        }
        val item = ToolItem(
            key = id,
            title = update.optString("title").ifBlank { existing?.title ?: "Tool" },
            kind = update.optString("kind").ifBlank { existing?.kind ?: "other" },
            status = update.optString("status").ifBlank { existing?.status ?: "pending" },
            detail = detail,
            added = added,
            removed = removed,
            diff = diff,
            output = output,
            files = files,
        )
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

    private companion object {
        const val CANCELLED = "\u0000cancelled"
        const val BYPASS_SETTING_ID = "orion-bypass"
    }
}

internal fun summarizeTextDiff(oldText: String, newText: String, maxLines: Int = 80): Triple<String, Int, Int> {
    val oldLines = if (oldText.isEmpty()) emptyList() else oldText.lines()
    val newLines = if (newText.isEmpty()) emptyList() else newText.lines()
    val oldSet = oldLines.toSet()
    val newSet = newLines.toSet()
    val removedLines = oldLines.filter { it !in newSet }
    val addedLines = newLines.filter { it !in oldSet }
    val diff = buildString {
        for (l in removedLines.take(maxLines / 2)) appendLine("- $l")
        for (l in addedLines.take(maxLines / 2)) appendLine("+ $l")
    }.trimEnd()
    return Triple(diff, addedLines.size, removedLines.size)
}

internal fun countUnifiedDiffLines(diff: String): Pair<Int, Int> {
    if (diff.isBlank()) return 0 to 0
    var added = 0
    var removed = 0
    for (line in diff.lineSequence()) {
        when {
            line.startsWith("+") && !line.startsWith("+++") -> added++
            line.startsWith("-") && !line.startsWith("---") -> removed++
        }
    }
    return added to removed
}
