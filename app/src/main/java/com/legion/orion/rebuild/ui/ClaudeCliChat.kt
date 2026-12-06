package com.legion.orion.rebuild.ui

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** Uses the official Claude Code CLI's bidirectional Agent SDK protocol. Each window owns one process. */
internal class ClaudeCliChat(
    private val scope: CoroutineScope,
    private val launch: suspend (List<String>) -> Process,
    private val events: ChatEvents,
    private val sessionOptions: List<String>,
) : NativeAgentChat {
    private val mutable = MutableStateFlow(AgentChatState(Agent.Claude))
    override val state = mutable.asStateFlow()
    private val outbound = Channel<String>(Channel.UNLIMITED)
    private val ready = CompletableDeferred<Unit>()
    private var child: Process? = null
    private val initId = UUID.randomUUID().toString()
    private val queue = ArrayDeque<UserMessage>()
    private var active: UserMessage? = null
    private var stopping = false
    private var messageId: String? = null
    private val partialKeys = mutableSetOf<String>()
    private val permissions = linkedMapOf<String, JSONObject>()
    private var advertisedPermission: String? = null
    private data class SettingChange(val requestId: String, val option: ChatSetting, val value: String)
    private var settingChange: SettingChange? = null

    override fun start(): Job = scope.launch(Dispatchers.IO) {
        try {
            val process = launch(COMMAND + sessionOptions)
            synchronized(this@ClaudeCliChat) {
                if (state.value.ended) { process.destroy(); return@launch }
                child = process
            }
            scope.launch(Dispatchers.IO) {
                // Discard diagnostics. Provider stderr can contain commands and credential details.
                runCatching { process.errorStream.use { input ->
                    val buffer = ByteArray(4096)
                    while (input.read(buffer) != -1) Unit
                } }
            }
            scope.launch(Dispatchers.IO) {
                try {
                    process.outputStream.bufferedWriter().use { writer ->
                        for (line in outbound) { writer.write(line); writer.newLine(); writer.flush() }
                    }
                } catch (_: Exception) { end("The Claude Code connection closed.") }
            }
            scope.launch(Dispatchers.IO) {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> runCatching { JSONObject(line) }.getOrNull()?.let(::receive) }
                    }
                    val code = process.waitFor()
                    val reason = when {
                        code == 127 -> "Install the official Claude Code CLI in Orion Linux, then reopen this chat."
                        !ready.isCompleted -> "Claude Code could not initialize. Install or update the official CLI. Native chat requires API or cloud provider credentials."
                        else -> "Claude Code exited (status $code)."
                    }
                    end(reason)
                } catch (_: Exception) { end("The Claude Code connection closed.") }
            }
            control(initId, "initialize")
            withTimeout(60_000) { ready.await() }
        } catch (_: Exception) {
            end("Could not start Claude Code. Install or update the official CLI, then reopen this chat.")
        }
    }

    @Synchronized override fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || state.value.ended) return
        val waiting = !state.value.connected || active != null || settingChange != null
        val user = UserMessage(UUID.randomUUID().toString(), prompt, waiting)
        if (waiting) { queue.addLast(user); add(user) } else begin(user)
    }

    private fun begin(user: UserMessage) {
        active = user
        stopping = false
        messageId = null
        partialKeys.clear()
        mutable.value = state.value.startTurn(user)
        events.turnStarted(user.text.lineSequence().first().take(120))
        sendFrame(JSONObject().put("type", "user").put("parent_tool_use_id", JSONObject.NULL)
            .put("session_id", "").put("message", JSONObject().put("role", "user").put("content", user.text)))
    }

    @Synchronized override fun cancel() {
        if (active == null || stopping) return
        clearQueue()
        interruptCurrent()
    }

    @Synchronized override fun editQueued(key: String, text: String): Boolean {
        val message = queue.editQueuedMessage(key, text) ?: return false
        put(message)
        return true
    }

    @Synchronized override fun sendNow(key: String) {
        if (!queue.moveQueuedMessageFirst(key)) return
        if (active != null) interruptCurrent()
        else if (state.value.connected && settingChange == null) queue.removeFirstOrNull()?.let(::begin)
    }

    private fun interruptCurrent() {
        val turn = active ?: return
        if (stopping) return
        stopping = true
        dismissPermissions()
        control(UUID.randomUUID().toString(), "interrupt")
        scope.launch {
            delay(10_000)
            synchronized(this@ClaudeCliChat) {
                if (active === turn && stopping) end("Claude Code did not acknowledge Stop. Reopen this chat to continue.")
            }
        }
    }

    @Synchronized override fun close() = end(null)

    @Synchronized override fun setOption(id: String, value: String) {
        if (!state.value.connected || state.value.ended || active != null || settingChange != null) return
        val option = state.value.settings.firstOrNull { it.id == id } ?: return
        if (value == option.current || option.choices.none { it.value == value }) return
        val change = SettingChange(UUID.randomUUID().toString(), option, value)
        settingChange = change
        mutable.value = state.value.copy(configuring = true)
        val request = when (id) {
            "model" -> JSONObject().put("subtype", "set_model").put("model", value)
            else -> JSONObject().put("subtype", "set_permission_mode").put("mode", value)
        }
        sendFrame(JSONObject().put("type", "control_request").put("request_id", change.requestId).put("request", request))
        scope.launch {
            delay(15_000)
            synchronized(this@ClaudeCliChat) {
                if (settingChange == change) end("Claude Code did not confirm the settings change. Reopen Chat to check the active settings.")
            }
        }
    }

    private fun readSettings(init: JSONObject?) {
        val available = init?.optJSONArray("models")
        val models = (0 until (available?.length() ?: 0)).mapNotNull { index ->
            val model = available?.optJSONObject(index) ?: return@mapNotNull null
            val value = model.optString("value").ifBlank { model.optString("id") }.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            ChatChoice(value, model.optString("displayName", value), model.optString("description"))
        }
        val currentModel = state.value.model ?: sessionOptions.getOrNull(sessionOptions.indexOf("--model") + 1)
            .takeIf { "--model" in sessionOptions }
        val settings = buildList {
            if (models.isNotEmpty()) add(ChatSetting("model", "Model", "model", currentModel, models))
            add(ChatSetting("permissions", "Permission mode", "mode", "default", listOf(
                ChatChoice("default", "Ask when needed", "Asks permission before shell commands or file writes."),
                ChatChoice("acceptEdits", "Auto-accept edits", "Applies file edits automatically; asks for shell commands."),
                ChatChoice("bypassPermissions", "Bypass permissions", "Full access: runs commands and edits files without asking for permission."),
                ChatChoice("plan", "Plan mode", "Explores the project and designs a plan before changing files."),
            )))
        }
        val commands = readCommands(init)
        val mcp = readStringNames(init?.optJSONArray("mcp_servers"))
        val tools = readStringNames(init?.optJSONArray("tools"))
        mutable.value = state.value.copy(
            connected = true,
            settings = settings,
            model = currentModel,
            commands = if (commands.isNotEmpty()) commands else state.value.commands,
            mcpServers = if (mcp.isNotEmpty()) mcp else state.value.mcpServers,
            tools = if (tools.isNotEmpty()) tools else state.value.tools,
        )
    }

    private fun readCommands(source: JSONObject?): List<ChatCommand> {
        val arr = source?.optJSONArray("slash_commands") ?: source?.optJSONArray("commands") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val el = arr.opt(i)) {
                is String -> el.takeIf { it.isNotBlank() }?.let { ChatCommand(it.removePrefix("/"), "") }
                is JSONObject -> el.optString("name").takeIf { it.isNotBlank() }?.let {
                    ChatCommand(it.removePrefix("/"), el.optString("description"))
                }
                else -> null
            }
        }
    }

    private fun readStringNames(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val el = arr.opt(i)) {
                is String -> el.takeIf { it.isNotBlank() }
                is JSONObject -> el.optString("name").ifBlank { el.optString("id") }.takeIf { it.isNotBlank() }
                else -> null
            }
        }
    }

    @Synchronized private fun receive(frame: JSONObject) {
        if (state.value.ended) return
        when (frame.optString("type")) {
            "control_response" -> {
                val response = frame.optJSONObject("response") ?: return
                val change = settingChange
                if (change != null && response.optString("request_id") == change.requestId) {
                    settingChange = null
                    val updated = change.option.copy(current = change.value)
                    if (response.optString("subtype") == "success") {
                        mutable.value = state.value.copy(settings = state.value.settings.map { if (it.id == updated.id) updated else it },
                            model = if (updated.id == "model") updated.currentLabel else state.value.model)
                    } else notice("Claude Code could not apply ${updated.label.lowercase()}.", true)
                    mutable.value = state.value.copy(configuring = false)
                    queue.removeFirstOrNull()?.let(::begin)
                    return
                }
                if (response.optString("request_id") != initId || ready.isCompleted) return
                if (response.optString("subtype") != "success") {
                    end("Claude Code declined protocol initialization. Update the official CLI and reopen this chat.")
                    return
                }
                readSettings(response.optJSONObject("response"))
                ready.complete(Unit)
                queue.removeFirstOrNull()?.let(::begin)
            }
            "control_request" -> permissionRequest(frame)
            "control_cancel_request" -> {
                val id = frame.optString("request_id")
                if (permissions.remove(id) != null) { markPermission(id, "cancelled"); syncApproval() }
            }
            "system" -> if (frame.optString("subtype") == "init") {
                val initModel = frame.optString("model").takeIf { it.isNotBlank() } ?: state.value.model
                val commands = readCommands(frame).ifEmpty { state.value.commands }
                val mcp = readStringNames(frame.optJSONArray("mcp_servers")).ifEmpty { state.value.mcpServers }
                val tools = readStringNames(frame.optJSONArray("tools")).ifEmpty { state.value.tools }
                mutable.value = state.value.copy(model = initModel, commands = commands, mcpServers = mcp, tools = tools)
            }
            "stream_event", "assistant", "user" -> {
                if (active == null || !frame.isNull("parent_tool_use_id")) return
                when (frame.optString("type")) {
                    "stream_event" -> frame.optJSONObject("event")?.let(::partial)
                    "assistant" -> frame.optJSONObject("message")?.let { assistant(it, frame.optString("uuid")) }
                    "user" -> blocks(frame.optJSONObject("message")) { _, block ->
                        if (block.optString("type") == "tool_result") {
                            val key = "tool-" + block.optString("tool_use_id")
                            val tool = state.value.items.firstOrNull { it.key == key } as? ToolItem
                            if (tool != null) {
                                val out = extractClaudeContent(block.opt("content")).take(6_000)
                                put(tool.copy(
                                    status = if (block.optBoolean("is_error")) "failed" else "completed",
                                    output = out.ifBlank { tool.output },
                                ))
                            }
                        }
                    }
                }
            }
            "result" -> {
                val turn = active ?: return
                val failed = frame.optBoolean("is_error") || frame.optString("subtype") != "success"
                val error = if (failed && !stopping) reportError(frame, turn) else null
                if (stopping) notice("Stopped", false)
                else if (error == null && state.value.items.asReversed().takeWhile { it.key != turn.key }.none { it is AgentText }) {
                    frame.optString("result").takeIf { it.isNotEmpty() }?.let { add(AgentText(UUID.randomUUID().toString(), it, false)) }
                }
                dismissPermissions()
                events.turnEnded(state.value.turnSummary(turn.key, stopping, error), error != null)
                active = null
                mutable.value = state.value.copy(working = false)
                queue.removeFirstOrNull()?.let(::begin)
            }
        }
    }

    private fun reportError(frame: JSONObject, turn: UserMessage): String {
        val reason = frame.optString("result").ifBlank { frame.optJSONArray("errors")?.optString(0).orEmpty() }.trim()
        val guidance = when {
            NOT_LOGGED_IN.matches(reason) ->
                "Native chat needs an Anthropic API key or supported cloud credentials in Orion Linux. For a Claude subscription, open Official apps or Terminal."
            reason.isNotEmpty() -> reason.take(800)
            else -> "Claude Code could not finish this turn. Check the API or cloud provider configuration."
        }
        // The CLI can also emit the same error as an assistant message immediately before the result.
        val items = state.value.items
        val start = items.indexOfLast { it.key == turn.key }
        if (start >= 0 && reason.isNotEmpty()) mutable.value = state.value.copy(items = items.filterIndexed { i, item ->
            i <= start || item !is AgentText || item.thought || item.text.trim() != reason
        })
        notice(guidance, true)
        return guidance
    }

    private fun partial(event: JSONObject) {
        when (event.optString("type")) {
            "message_start" -> messageId = event.optJSONObject("message")?.optString("id")
            "content_block_delta" -> {
                val id = messageId ?: return
                val delta = event.optJSONObject("delta") ?: return
                val deltaType = delta.optString("type")
                val index = event.optInt("index")
                when (deltaType) {
                    "text_delta" -> {
                        val key = "text-$id-$index"
                        partialKeys.add(key)
                        val prior = state.value.items.firstOrNull { it.key == key } as? AgentText
                        put(AgentText(key, prior?.text.orEmpty() + delta.optString("text"), thought = false))
                    }
                    "thinking_delta" -> {
                        val key = "thought-$id-$index"
                        partialKeys.add(key)
                        val prior = state.value.items.firstOrNull { it.key == key } as? AgentText
                        put(AgentText(key, prior?.text.orEmpty() + delta.optString("thinking"), thought = true))
                    }
                }
            }
        }
    }

    private fun assistant(message: JSONObject, frameId: String) {
        val id = message.optString("id").ifBlank { UUID.randomUUID().toString() }
        blocks(message) { index, block ->
            when (block.optString("type")) {
                "text" -> {
                    val text = block.optString("text")
                    if (text.isNotEmpty()) {
                        val prefix = "text-$id-"
                        val candidates = state.value.items.filterIsInstance<AgentText>()
                            .filter { !it.thought && it.key in partialKeys && it.key.startsWith(prefix) && text.startsWith(it.text) }
                        val existing = candidates.firstOrNull { it.key == "$prefix$index" && it.text == text }
                            ?: candidates.maxByOrNull { it.text.length }
                        val key = existing?.key ?: "text-${frameId.ifBlank { id }}-$index"
                        partialKeys.remove(key)
                        put(AgentText(key, text, thought = false))
                    }
                }
                "thinking" -> {
                    val thought = block.optString("thinking")
                    if (thought.isNotEmpty()) {
                        val prefix = "thought-$id-"
                        val existing = state.value.items.filterIsInstance<AgentText>()
                            .firstOrNull { it.thought && it.key.startsWith(prefix) && thought.startsWith(it.text) }
                        val key = existing?.key ?: "thought-${frameId.ifBlank { id }}-$index"
                        partialKeys.remove(key)
                        put(AgentText(key, thought, thought = true))
                    }
                }
                "tool_use" -> {
                    val key = "tool-" + block.optString("id")
                    val name = block.optString("name", "Tool")
                    val input = block.optJSONObject("input")
                    if (name == "TodoWrite") {
                        val todos = input?.optJSONArray("todos")
                        if (todos != null) {
                            val entries = (0 until todos.length()).mapNotNull { i ->
                                val t = todos.optJSONObject(i) ?: return@mapNotNull null
                                val step = t.optString("content").ifBlank { t.optString("activeForm") }
                                step.takeIf { it.isNotBlank() }?.let { it to t.optString("status", "pending") }
                            }
                            if (entries.isNotEmpty()) put(PlanItem("claude-plan", entries))
                        }
                        return@blocks
                    }
                    put(buildClaudeToolItem(key, name, input))
                }
            }
        }
    }

    private fun buildClaudeToolItem(key: String, name: String, input: JSONObject?): ToolItem {
        val lower = name.lowercase()
        val path = input?.optString("file_path")?.takeIf(String::isNotBlank)
            ?: input?.optString("path")?.takeIf(String::isNotBlank)
            ?: input?.optString("notebook_path")?.takeIf(String::isNotBlank)
            ?: ""
        val kind = when {
            lower == "bash" || "exec" in lower -> "execute"
            lower == "read" || lower == "view" -> "read"
            lower in setOf("edit", "write", "multiedit", "notebookedit") -> "edit"
            lower in setOf("grep", "glob", "websearch") -> "search"
            lower == "webfetch" -> "fetch"
            else -> "other"
        }
        return when (kind) {
            "execute" -> {
                val cmd = input?.optString("command").orEmpty()
                val desc = input?.optString("description").orEmpty()
                ToolItem(key, cmd.ifBlank { name }, kind, "in_progress", listOfNotNull(desc.takeIf(String::isNotBlank), cmd.takeIf(String::isNotBlank)).joinToString("\n"))
            }
            "edit" -> {
                var diff = ""
                var added = 0
                var removed = 0
                val files = mutableListOf<ToolFileChange>()
                if (input != null) {
                    if (lower == "multiedit" && input.has("edits")) {
                        val edits = input.optJSONArray("edits")
                        val sb = StringBuilder()
                        for (i in 0 until (edits?.length() ?: 0)) {
                            val e = edits?.optJSONObject(i) ?: continue
                            val (p, a, r) = summarizeTextDiff(e.optString("old_string"), e.optString("new_string"))
                            if (p.isNotBlank()) sb.appendLine(p)
                            added += a; removed += r
                        }
                        diff = sb.toString().trimEnd()
                    } else if (lower == "write" && input.has("content")) {
                        val (p, a, r) = summarizeTextDiff("", input.optString("content"))
                        diff = p; added = a; removed = r
                    } else if (input.has("old_string") || input.has("new_string")) {
                        val (p, a, r) = summarizeTextDiff(input.optString("old_string"), input.optString("new_string"))
                        diff = p; added = a; removed = r
                    }
                }
                if (path.isNotBlank()) {
                    files.add(ToolFileChange(path, if (lower == "write") "add" else "update", diff, added, removed))
                }
                ToolItem(key, if (path.isNotBlank()) "${if (lower == "write") "Write" else "Edit"} ${path.substringAfterLast('/')}" else name,
                    "edit", "in_progress", path, added, removed, diff, files = files)
            }
            "read" -> ToolItem(key, if (path.isNotBlank()) "Read ${path.substringAfterLast('/')}" else name, "read", "in_progress", path)
            "search" -> {
                val pattern = input?.optString("pattern")?.takeIf(String::isNotBlank)
                    ?: input?.optString("query")?.takeIf(String::isNotBlank)
                    ?: ""
                val title = when {
                    pattern.isNotBlank() && path.isNotBlank() -> "$name · $pattern (${path.substringAfterLast('/')})"
                    pattern.isNotBlank() -> "$name · $pattern"
                    else -> name
                }
                ToolItem(key, title, "search", "in_progress", listOfNotNull(pattern.takeIf(String::isNotBlank), path.takeIf(String::isNotBlank)).joinToString("\n"))
            }
            "fetch" -> {
                val url = input?.optString("url").orEmpty()
                ToolItem(key, url.ifBlank { name }, "fetch", "in_progress", url)
            }
            else -> ToolItem(key, name, "other", "in_progress", path.ifBlank { input?.toString()?.take(600).orEmpty() })
        }
    }

    private fun extractClaudeContent(content: Any?): String = when (content) {
        is String -> content
        is JSONArray -> (0 until content.length()).mapNotNull { i ->
            when (val item = content.opt(i)) {
                is JSONObject -> if (item.optString("type") == "text") item.optString("text") else item.optString("content")
                is String -> item
                else -> null
            }
        }.joinToString("\n")
        else -> ""
    }

    private fun blocks(message: JSONObject?, action: (Int, JSONObject) -> Unit) {
        val content = message?.optJSONArray("content") ?: return
        for (i in 0 until content.length()) content.optJSONObject(i)?.let { action(i, it) }
    }

    private fun permissionRequest(frame: JSONObject) {
        val id = frame.optString("request_id").takeIf { it.isNotBlank() } ?: return
        val request = frame.optJSONObject("request")
        val input = request?.optJSONObject("input")
        if (request?.optString("subtype") != "can_use_tool" || input == null) {
            respond(id, null)
            return
        }
        val name = request.optString("tool_name")
        if (active == null || stopping || name.isBlank() || name == "AskUserQuestion" || input.toString().length > 16_000) {
            respond(id, JSONObject().put("behavior", "deny").put("message", "This request requires review in the official terminal UI."))
            return
        }
        val mode = state.value.settings.firstOrNull { it.id == "permissions" }?.current
        if (mode == "bypassPermissions") {
            respond(id, JSONObject().put("behavior", "allow").put("updatedInput", input))
            return
        }
        if (id in permissions) return
        val title = "$name\n" + input.toString(2)
        permissions[id] = input
        add(PermissionItem("permission-$id", title, OPTIONS))
        if (permissions.size == 1) syncApproval()
    }

    @Synchronized override fun choose(itemKey: String, optionId: String) {
        if (optionId != "allow" && optionId != "deny") return
        val id = itemKey.removePrefix("permission-")
        val input = permissions.remove(id) ?: return
        val decision = if (optionId == "allow") JSONObject().put("behavior", "allow").put("updatedInput", input)
            else JSONObject().put("behavior", "deny").put("message", "The user denied this request.")
        respond(id, decision)
        markPermission(id, optionId)
        syncApproval()
    }

    private fun markPermission(id: String, choice: String) {
        val item = state.value.items.firstOrNull { it.key == "permission-$id" } as? PermissionItem ?: return
        put(item.copy(chosen = choice))
    }

    private fun syncApproval() {
        val next = permissions.keys.firstOrNull()
        if (next == advertisedPermission) return
        if (advertisedPermission != null) events.permissionSettled()
        advertisedPermission = next
        val id = next ?: return
        val key = "permission-$id"
        val item = state.value.items.firstOrNull { it.key == key } as? PermissionItem ?: return
        events.needsPermission(item.title, { choose(key, "allow") }, { choose(key, "deny") })
    }

    private fun dismissPermissions() {
        if (permissions.isEmpty()) return
        for (id in permissions.keys) {
            respond(id, JSONObject().put("behavior", "deny").put("message", "The request was cancelled."))
            markPermission(id, "cancelled")
        }
        permissions.clear()
        syncApproval()
    }

    private fun respond(id: String, decision: JSONObject?) {
        val response = JSONObject().put("request_id", id)
        if (decision == null) response.put("subtype", "error").put("error", "Unsupported control request")
        else response.put("subtype", "success").put("response", decision)
        sendFrame(JSONObject().put("type", "control_response").put("response", response))
    }

    private fun control(id: String, type: String) = sendFrame(JSONObject().put("type", "control_request")
        .put("request_id", id).put("request", JSONObject().put("subtype", type)))

    private fun sendFrame(frame: JSONObject) { outbound.trySend(frame.toString()) }
    private fun notice(text: String, error: Boolean) = add(ChatNotice(UUID.randomUUID().toString(), text, error))
    private fun add(item: ChatItem) { mutable.value = state.value.copy(items = state.value.items + item) }
    private fun put(item: ChatItem) {
        val items = state.value.items
        if (items.none { it.key == item.key }) add(item)
        else mutable.value = state.value.copy(items = items.map { if (it.key == item.key) item else it })
    }

    private fun clearQueue() {
        queue.clear()
        mutable.value = state.value.copy(items = state.value.items.filterNot { it is UserMessage && it.queued })
    }

    @Synchronized private fun end(reason: String?) {
        if (state.value.ended) return
        dismissPermissions()
        clearQueue()
        if (reason != null) notice(reason, true)
        if (active != null) events.turnEnded(reason ?: "Chat closed", reason != null)
        active = null
        settingChange = null
        mutable.value = state.value.copy(ended = true, working = false, connected = false, configuring = false)
        ready.complete(Unit)
        outbound.close()
        child?.destroy()
    }

    private companion object {
        val NOT_LOGGED_IN = Regex("""Not logged in(?:\s*[·.:\-–—]?\s*Please run /login)?[.!]?""", RegexOption.IGNORE_CASE)
        val OPTIONS = listOf(PermissionOption("allow", "Allow once", "allow_once"), PermissionOption("deny", "Deny", "reject_once"))
        // Login shell loads the owner's guest provider environment. Only fixed arguments are passed to bash.
        val COMMAND = listOf("/bin/bash", "-lc", "export IS_SANDBOX=1 PATH=\"/root/.local/bin:/root/.local/node/bin:\$PATH\"; exec claude \"\$@\"",
            "orion-claude", "--bare", "--print", "--verbose", "--input-format", "stream-json",
            "--output-format", "stream-json", "--include-partial-messages", "--permission-mode", "default", "--permission-prompt-tool", "stdio")
    }
}
