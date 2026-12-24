package com.legion.orion.rebuild.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/*
 * Orion's native agent chat, driven over the Agent Client Protocol (ACP): JSON-RPC 2.0, one message per
 * line on the agent's stdin and stdout. The agent streams its reply, tool calls and plan as
 * `session/update` notifications and asks for permission with `session/request_permission`. The same
 * client works for agents that speak ACP, including Antigravity and Grok Build.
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
    val activeTurnStartedAtMs: Long? = null,
    val lastTurnDurationMs: Long? = null,
    val lastStopReason: String? = null,
    val activeMessageKey: String? = null,
    val nextMessageKey: String? = null,
    // Local recovery only. Never include these in transcript, export or provider replay.
    val unsent: List<UserMessage> = emptyList(),
    // Immutable across streamed reply frames. The checkpoint observer never scans the transcript.
    val waitingText: List<UserMessage> = items.mapNotNull { (it as? UserMessage)?.takeIf { msg -> msg.queued } },
) {
    fun withQueued(message: UserMessage): AgentChatState {
        require(message.queued)
        if (waitingText.none { it.key == message.key }) {
            return copy(items = items + message, waitingText = waitingText + message)
        }
        return copy(items = items.map { if (it.key == message.key) message else it },
            waitingText = waitingText.map { if (it.key == message.key) message else it })
    }

    fun clearWaiting() = copy(items = items.filterNot { it is UserMessage && it.queued },
        nextMessageKey = null, waitingText = emptyList())

    fun disconnected(unexpected: Boolean): AgentChatState {
        val waiting = items.filterIsInstance<UserMessage>().filter { it.queued }
        return copy(connected = false, ended = true, working = false, configuring = false,
            activeMessageKey = null, nextMessageKey = null, activeTurnStartedAtMs = null,
            items = items.filterNot { it is UserMessage && it.queued },
            waitingText = emptyList(),
            unsent = if (unexpected) unsent + waiting else emptyList())
    }

    fun startTurn(message: UserMessage): AgentChatState {
        // The preceding reply can stream below a queued bubble before its turn starts.
        val transcript = if (message.queued) items.filterNot { it.key == message.key } else items
        return copy(
            working = true,
            activeMessageKey = message.key,
            waitingText = if (message.queued) waitingText.filterNot { it.key == message.key } else waitingText,
            nextMessageKey = null,
            activeTurnStartedAtMs = System.currentTimeMillis(),
            lastStopReason = null,
            items = transcript + message.copy(queued = false),
        )
    }

    fun finishTurn(stopped: Boolean = false, failed: Boolean = false): AgentChatState {
        val elapsed = activeTurnStartedAtMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) }
        val reason = when {
            stopped -> "stopped"
            failed -> "error"
            else -> "completed"
        }
        return copy(
            working = false,
            activeMessageKey = null,
            nextMessageKey = null,
            activeTurnStartedAtMs = null,
            lastTurnDurationMs = elapsed ?: lastTurnDurationMs,
            lastStopReason = reason,
        )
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

/** Bind Send now to the queued text and the specific turn visible when the action was offered. */
internal class QueuePromotion(val message: UserMessage, frame: AgentChatState) {
    private val agent = frame.agent
    private val turn = frame.activeMessageKey
    private val working = frame.working
    private val available = frame.connected && !frame.ended && frame.nextMessageKey == null

    fun current(state: AgentChatState): Boolean =
        available && state.agent == agent && message.queued && state.connected && !state.ended && state.nextMessageKey == null &&
            state.working == working && (!working || turn != null) && state.activeMessageKey == turn
}

/** Called under the adapter lock before any interrupt, permission response or queue mutation. */
internal inline fun <T> ArrayDeque<T>.promote(
    request: QueuePromotion, state: AgentChatState, message: (T) -> UserMessage,
): Boolean {
    if (!request.current(state)) return false
    val index = indexOfFirst { message(it) == request.message }
    if (index < 0) return false
    if (index > 0) addFirst(removeAt(index))
    return true
}

internal interface NativeAgentChat {
    val state: StateFlow<AgentChatState>
    fun start(): Job
    fun send(text: String): Boolean = sendWithMedia(text, emptyList())
    /** True means the local adapter started or queued a turn, not that the server received it. */
    fun sendWithMedia(text: String, mediaFiles: List<File>): Boolean
    fun editQueued(key: String, text: String): Boolean
    fun sendNow(request: QueuePromotion): Boolean
    fun choose(itemKey: String, optionId: String)
    fun cancel()
    fun close()
    fun setOption(id: String, value: String) {}
}

/** UI frames can lag a disconnect. Check the current state under the adapter's send lock. */
internal fun NativeAgentChat.acceptDraft(text: String, mediaFiles: List<File> = emptyList()): Boolean =
    synchronized(this) {
        val current = state.value
        current.connected && !current.ended && sendWithMedia(text, mediaFiles)
    }

// Providers advance their queue under the same monitor. Recheck after waiting for it.
internal fun NativeAgentChat.cancelIfCurrent(isCurrent: () -> Boolean): Boolean = synchronized(this) {
    if (!state.value.working || !isCurrent()) return false
    cancel()
    true
}

internal interface ChatEvents {
    fun turnStarted(summary: String)
    fun turnEnded(summary: String, failed: Boolean)
    fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit)
    fun needsChatReview(title: String) {}
    fun permissionSettled()
}

internal class AcpChat(
    val agent: Agent,
    private val scope: CoroutineScope,
    private val workspace: String,
    private val launch: suspend (List<String>) -> Process,
    /** Called when a turn starts, needs a decision, or ends, so the shell can show it as a job. */
    private val events: ChatEvents?,
    initialItems: List<ChatItem> = emptyList(),
    private val resumeSessionId: String? = null,
    private val onSessionId: (String) -> Unit = {},
    /** The owner chose "bypass" for this agent before. */
    autoApprove: Boolean = false,
) : NativeAgentChat {
    private val _state = MutableStateFlow(AgentChatState(agent, items = initialItems))
    override val state: StateFlow<AgentChatState> = _state.asStateFlow()

    private val processLock = Any()
    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false
    @Volatile private var sessionId: String? = resumeSessionId
    private var replay: AcpReplay? = null
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val queue = ArrayDeque<QueuedPrompt>()
    private data class QueuedPrompt(val message: UserMessage, val mediaFiles: List<File>)
    private var keys = 0
    private val stderr = StringBuilder()
    @Volatile private var autoApprovePermissions = autoApprove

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
            synchronized(this@AcpChat) { replay = null }
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (closed) return@launch
            val message = if (error is TimeoutCancellationException) "${agent.label} did not respond while connecting."
                else error.message ?: "${agent.label} could not start."
            notice(message, error = true)
            disconnect()
        }
    }

    private suspend fun initialize(command: List<String>): JSONObject {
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
            throw CancellationException("Chat closed")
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
        return init.getJSONObject("result")
    }

    private suspend fun connect(command: List<String>) {
        initialize(command)
        val child = process ?: throw IOException("${agent.label} stopped while connecting.")
        val params = JSONObject().put("cwd", workspace).put("mcpServers", JSONArray())
        val response = if (resumeSessionId == null) {
            request("session/new", params)
        } else {
            synchronized(this) { replay = AcpReplay() }
            request("session/load", params.put("sessionId", resumeSessionId))
        }
        response.optJSONObject("error")?.let { error(errorText(it)) }
        val result = response.getJSONObject("result")
        val id = resumeSessionId ?: result.getString("sessionId")
        sessionId = id
        synchronized(this) {
            val history = replay?.items?.values?.toList().orEmpty()
            replay = null
            if (history.isNotEmpty()) {
                _state.update { state ->
                    val queued = state.items.filterIsInstance<UserMessage>().filter { it.queued }
                    state.copy(items = history + queued)
                }
            }
        }
        if (!closed) onSessionId(id)
        val options = result.optJSONArray("configOptions")
        if (options != null && options.length() > 0) {
            var confirmed: JSONArray = options
            val preferences = if (agent == Agent.Antigravity && resumeSessionId == null)
                listOf("model" to PREFERRED_MODEL, "thought_level" to PREFERRED_EFFORT) else emptyList()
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

    /** Pick the preferred model for new Antigravity conversations. */
    private suspend fun chooseModel(models: JSONObject?) {
        models ?: return
        val available = models.optJSONArray("availableModels") ?: JSONArray()
        val current = models.optString("currentModelId").ifBlank { null }
        val catalog = available.objects()
        var selected = current
        val matches = if (agent == Agent.Antigravity && resumeSessionId == null) catalog.filter {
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

    @Synchronized override fun sendWithMedia(text: String, mediaFiles: List<File>): Boolean {
        val message = text.trim()
        val current = _state.value
        if (closed || current.ended || (message.isEmpty() && mediaFiles.isEmpty())) return false
        // The reader detaches the pipe before publishing the disconnected state.
        if (current.connected && (writer == null || sessionId == null)) return false
        val resolved = message.ifEmpty { "Inspect the attached media." }
        if (current.working || current.configuring || !current.connected) {
            val queued = UserMessage(key(), resolved, queued = true)
            queue.addLast(QueuedPrompt(queued, mediaFiles))
            _state.update { it.withQueued(queued) }
            return true
        }
        prompt(resolved, mediaFiles = mediaFiles)
        return true
    }

    @Synchronized override fun editQueued(key: String, text: String): Boolean {
        val idx = queue.indexOfFirst { it.message.key == key }
        val value = text.trim()
        if (idx < 0 || value.isEmpty()) return false
        val updated = queue[idx].message.copy(text = value)
        queue[idx] = queue[idx].copy(message = updated)
        _state.update { it.withQueued(updated) }
        return true
    }

    @Synchronized override fun sendNow(request: QueuePromotion): Boolean {
        if (closed || writer == null) return false
        if (!queue.promote(request, state.value) { it.message }) return false
        _state.update { it.copy(nextMessageKey = request.message.key) }
        if (_state.value.working) interruptCurrent() else drainQueue()
        return true
    }

    private fun prompt(message: String, item: UserMessage? = null, mediaFiles: List<File> = emptyList()) {
        val id = sessionId ?: return
        val userMessage = item ?: UserMessage(key(), message)
        _state.update { it.startTurn(userMessage) }
        events?.turnStarted(message.lineSequence().first().take(120))
        scope.launch(Dispatchers.IO) {
            val blocks = JSONArray()
            mediaFiles.forEach { file ->
                encodeImageAttachment(file)?.let { (mime, b64) ->
                    blocks.put(JSONObject().put("type", "image").put("mimeType", mime).put("data", b64))
                }
            }
            blocks.put(JSONObject().put("type", "text").put("text", message))
            val response = request("session/prompt", JSONObject().put("sessionId", id)
                .put("prompt", blocks))
            val error = response.optJSONObject("error")
            if (error != null) notice(errorText(error), error = true)
            val stop = response.optJSONObject("result")?.optString("stopReason").orEmpty()
            if (stop == "refusal") notice("${agent.label} declined this request.", error = true)
            synchronized(this@AcpChat) {
                if (closed) return@launch
                val cancelled = stop == "cancelled"
                val summary = _state.value.turnSummary(userMessage.key, cancelled, error?.let(::errorText))
                if (cancelled) notice("Stopped", error = false)
                cancelPermissions()
                events?.turnEnded(summary, failed = error != null)
                _state.update { it.finishTurn(stopped = cancelled, failed = error != null) }
                drainQueue()
            }
        }
    }

    @Synchronized private fun drainQueue() {
        if (!_state.value.connected || _state.value.working || _state.value.configuring || _state.value.ended) return
        val next = queue.removeFirstOrNull() ?: return
        prompt(next.message.text, next.message, next.mediaFiles)
    }

    /** Stops the current turn. The conversation stays open. */
    @Synchronized override fun cancel() {
        if (!_state.value.working) return
        queue.clear()
        _state.update { it.clearWaiting() }
        interruptCurrent()
    }

    private fun interruptCurrent() {
        val id = sessionId ?: return
        notify("session/cancel", JSONObject().put("sessionId", id))
        cancelPermissions()
    }

    override fun close() {
        closed = true
        detachProcess()?.destroy()
        pending.values.forEach { it.cancel() }
        synchronized(this) {
            queue.clear()
            permissionReplies.clear()
            replay = null
            if (_state.value.working) events?.turnEnded("Stopped", failed = false)
            _state.update { it.disconnected(unexpected = false) }
        }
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
        val first = permissionReplies.keys.firstOrNull() == itemKey
        val respond = permissionReplies.remove(itemKey) ?: return
        replace(item.copy(chosen = optionId))
        respond(optionId)
        if (first) {
            events?.permissionSettled()
            publishPermission()
        }
    }

    // All changes use the same adapter lock. Only the oldest prompt owns the job notification.
    private val permissionReplies = linkedMapOf<String, (String) -> Unit>()

    private fun publishPermission() {
        val key = permissionReplies.keys.firstOrNull() ?: return
        val item = _state.value.items.firstOrNull { it.key == key } as? PermissionItem ?: return
        val allow = item.options.singleOrNull { it.kind == "allow_once" }
        val deny = item.options.singleOrNull { it.kind == "reject_once" }
        if (allow == null || deny == null) events?.needsChatReview(item.title)
        else events?.needsPermission(item.title,
            allow = { choose(key, allow.id) },
            deny = { choose(key, deny.id) })
    }

    private fun cancelPermissions() {
        // Resolve the advertised prompt last to avoid advertising cancelled requests.
        permissionReplies.keys.toList().asReversed().forEach { choose(it, CANCELLED) }
    }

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

    @Synchronized private fun disconnect() {
        cancelPermissions()
        queue.clear()
        _state.update { it.disconnected(unexpected = !closed) }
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
        disconnect()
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
        if (method != "session/request_permission" || events == null) {
            // Orion does not offer file or terminal access through ACP; the agent uses its own tools.
            reply(id, error = JSONObject().put("code", -32601).put("message", "Orion does not support $method"))
            return
        }
        if (!matchesSession(params)) {
            reply(id, JSONObject().put("outcome", JSONObject().put("outcome", "cancelled")))
            return
        }
        val call = params.optJSONObject("toolCall") ?: JSONObject()
        val title = call.optString("title").ifBlank { "${agent.label} wants to use a tool" }
        val raw = params.optJSONArray("options") ?: JSONArray()
        val options = (0 until raw.length()).map { raw.getJSONObject(it) }
            .map { PermissionOption(it.optString("optionId"), it.optString("name"), it.optString("kind")) }
        if (options.isEmpty() || options.any { it.id.isBlank() || it.id == CANCELLED } ||
            options.distinctBy { it.id }.size != options.size) {
            reply(id, JSONObject().put("outcome", JSONObject().put("outcome", "cancelled")))
            notice("The agent sent ambiguous approval options. Request cancelled.", error = true)
            return
        }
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
        if (permissionReplies.size == 1) publishPermission()
    }

    @Synchronized private fun handleNotification(method: String, params: JSONObject) {
        if (closed || method != "session/update" || !matchesSession(params)) return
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
            "user_message_chunk" -> appendReplayedUser(update)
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

    private fun matchesSession(params: JSONObject): Boolean {
        val id = params.optString("sessionId")
        val current = sessionId
        return id.isEmpty() || current == null || id == current
    }

    private fun appendText(text: String, thought: Boolean) {
        if (text.isEmpty()) return
        replay?.let { history ->
            val last = history.lastItem as? AgentText
            history.put(if (last != null && last.thought == thought) last.copy(text = last.text + text)
                else AgentText("text-" + key(), text, thought))
            return
        }
        _state.update { s ->
            val last = s.items.lastOrNull()
            if (last is AgentText && last.thought == thought) s.copy(items = s.items.dropLast(1) + last.copy(text = last.text + text))
            else s.copy(items = s.items + AgentText("text-" + key(), text, thought))
        }
    }

    private fun appendReplayedUser(update: JSONObject) {
        val history = replay ?: return
        val meta = update.optJSONObject("_meta")
        if (meta?.optBoolean("hideFromScrollback") == true) return
        val text = contentText(update.opt("content"))
        if (text.isEmpty()) return
        val promptIndex = meta?.optLong("promptIndex", -1L) ?: -1L
        val last = (history.lastItem as? UserMessage)?.takeIf { promptIndex == history.promptIndex }
        history.put(last?.copy(text = last.text + text) ?: UserMessage("user-" + key(), text))
        history.promptIndex = promptIndex
    }

    private fun upsertTool(update: JSONObject, created: Boolean) {
        val id = "tool-" + update.optString("toolCallId")
        val history = replay
        val existing = (if (history != null) history.items[id]
            else _state.value.items.firstOrNull { it.key == id }) as? ToolItem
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
    private fun upsert(item: ChatItem) {
        replay?.put(item) ?: _state.update { s ->
            if (s.items.any { it.key == item.key }) s.copy(items = s.items.map { if (it.key == item.key) item else it })
            else s.copy(items = s.items + item)
        }
    }
    private fun replace(item: ChatItem) = _state.update { state ->
        state.copy(items = state.items.map { if (it.key == item.key) item else it })
    }
    @Synchronized private fun key() = (keys++).toString()

    private class AcpReplay {
        val items = LinkedHashMap<String, ChatItem>()
        var promptIndex = -1L
        private var lastKey: String? = null
        val lastItem: ChatItem? get() = lastKey?.let(items::get)

        fun put(item: ChatItem) {
            if (items.put(item.key, item) == null) lastKey = item.key
        }
    }

    companion object {
        private const val CANCELLED = "\u0000cancelled"
        const val BYPASS_SETTING_ID = "orion-bypass"

        suspend fun listSessions(agent: Agent, workspace: String, launch: suspend (List<String>) -> Process): List<AgentConversation> =
            withContext(Dispatchers.IO) {
                val client = AcpChat(agent, this, workspace, launch, events = null)
                try {
                    withTimeout(15_000) {
                        val init = client.initialize(requireNotNull(agent.acpCommand))
                        val capabilities = init.optJSONObject("agentCapabilities")?.optJSONObject("sessionCapabilities")
                        check(capabilities?.optJSONObject("list") != null) {
                            "This version of ${agent.label} does not expose conversation history to Orion."
                        }
                        client.readSessionList()
                    }
                } finally {
                    client.close()
                }
            }
    }

    private suspend fun readSessionList(): List<AgentConversation> {
        val sessions = LinkedHashMap<String, AgentConversation>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val params = JSONObject().put("cwd", workspace)
            cursor?.let { params.put("cursor", it) }
            val response = request("session/list", params)
            response.optJSONObject("error")?.let { error(errorText(it)) }
            val result = response.getJSONObject("result")
            val entries = result.optJSONArray("sessions")?.objects().orEmpty()
            for (entry in entries) {
                val id = entry.optString("sessionId")
                if (id.isBlank() || entry.optString("cwd").trimEnd('/') != workspace.trimEnd('/')) continue
                val updatedAt = runCatching { Instant.parse(entry.getString("updatedAt")).toEpochMilli() }.getOrDefault(0L)
                val title = if (entry.isNull("title")) "" else entry.optString("title")
                sessions[id] = AgentConversation(id, title.ifBlank { "Untitled conversation" }, updatedAt)
            }
            cursor = if (result.isNull("nextCursor")) null else result.optString("nextCursor").takeIf(String::isNotBlank)
        } while (cursor != null && seenCursors.add(cursor))
        return sessions.values.sortedByDescending { it.updatedAt }
    }
}

internal suspend fun listAcpSessions(agent: Agent, workspace: String, launch: suspend (List<String>) -> Process): List<AgentConversation> =
    AcpChat.listSessions(agent, workspace, launch)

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

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

/**
 * Downsamples and Base64-encodes a local image attachment so ACP and Claude Code agents receive
 * visual input alongside workspace file paths without blowing IPC buffer limits.
 */
internal fun encodeImageAttachment(file: File, maxDimension: Int = 1280): Pair<String, String>? {
    if (!file.isFile || file.extension.lowercase() !in IMAGE_EXTENSIONS) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
            sample *= 2
        }
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        try {
            val out = ByteArrayOutputStream()
            val isPng = file.extension.equals("png", ignoreCase = true)
            val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            bitmap.compress(format, 82, out)
            val bytes = if (out.size() > 750 * 1024 && isPng) {
                ByteArrayOutputStream().also { jpgOut -> bitmap.compress(Bitmap.CompressFormat.JPEG, 82, jpgOut) }.toByteArray()
            } else out.toByteArray()
            val mime = if (bytes.size < out.size() || !isPng) "image/jpeg" else "image/png"
            mime to Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()
}
