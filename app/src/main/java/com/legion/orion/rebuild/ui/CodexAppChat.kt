package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONException
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException

/** Stdio client for one Codex app-server thread, started here or resumed from the shared history. */
internal class CodexAppChat(
    private val scope: CoroutineScope,
    private val workspace: String,
    private val launch: suspend (List<String>) -> Process,
    private val events: ChatEvents,
    private val workspaceTools: OrionWorkspaceTools? = null,
    initialItems: List<ChatItem> = emptyList(),
    private val resumeThreadId: String? = null,
    private val onThreadIdentified: (String) -> Unit = {},
    /** What the owner last chose for this agent. Access also applies to a resumed chat; its model stays as it was. */
    private val defaults: Map<String, String> = emptyMap(),
) : NativeAgentChat {
    private val mutable = MutableStateFlow(AgentChatState(Agent.Codex, items = initialItems))
    override val state = mutable.asStateFlow()
    private val outbound = Channel<String>(Channel.UNLIMITED)
    private val responses = mutableMapOf<Int, (JSONObject) -> Unit>()
    private data class QueuedTurn(val message: UserMessage, val mediaFiles: List<File>)
    private val queue = ArrayDeque<QueuedTurn>()
    private data class Approval(val id: Any, val item: PermissionItem, val answer: (String) -> Unit)
    private val approvals = linkedMapOf<String, Approval>()
    private val workspaceCalls = mutableSetOf<Job>()
    private var workspaceWritable = false
    private var fullAccess = false
    private var child: Process? = null
    private var thread: String? = null
    private var active: QueuedTurn? = null
    private var turn: String? = null
    private var lastTurn: String? = null
    private var stopRequested = false
    private var interruptSent = false
    private var sequence = 0
    private var closed = false
    private var worker: Job? = null
    private data class ModelOption(val choice: ChatChoice, val defaultEffort: String?, val efforts: List<ChatChoice>)
    private val models = linkedMapOf<String, ModelOption>()
    private val modelCursors = mutableSetOf<String>()
    private var selectedModel: String? = null
    private var selectedEffort: String? = null
    private var modelSettingsChanged = false

    @Synchronized override fun start(): Job = worker ?: scope.launch(Dispatchers.IO) {
        val deadline = scope.launch {
            delay(90_000)
            synchronized(this@CodexAppChat) { if (!closed && thread == null) end("Codex did not finish starting within 90 seconds.") }
        }
        try {
            val proc = launch(CODEX_APP_SERVER_COMMAND)
            synchronized(this@CodexAppChat) {
                if (closed) { proc.destroy(); return@launch }
                child = proc
            }
            val writer = scope.launch(Dispatchers.IO) {
                try {
                    proc.outputStream.bufferedWriter().use { stream ->
                        for (line in outbound) { stream.write(line); stream.newLine(); stream.flush() }
                    }
                } catch (e: IOException) { end("Codex connection closed while sending a request.") }
            }
            // Stderr carries CLI diagnostics and can contain environment-specific details. Drain it without adding it to chat.
            val errors = scope.launch(Dispatchers.IO) { runCatching { proc.errorStream.bufferedReader().use { while (it.readLine() != null) Unit } } }
            try {
                initialize()
                proc.inputStream.bufferedReader().useLines { lines -> lines.filter(String::isNotBlank).forEach { receive(JSONObject(it)) } }
                end("Codex app-server stopped (exit ${proc.waitFor()}). Reopen Chat to reconnect.")
            } finally {
                proc.destroy()
                outbound.close()
                writer.cancel()
                errors.cancel()
            }
        } catch (_: JSONException) { end("Codex sent an incompatible response. Check the installed CLI version.") }
        catch (e: Exception) { end(e.message ?: "Unable to start Codex app-server.") }
        finally { deadline.cancel() }
    }.also { worker = it }

    @Synchronized private fun initialize() {
        if (closed) return
        request("initialize", codexInitializeParams(experimental = workspaceTools != null)) {
            emit(obj("method" to "initialized"))
            listModels(null)
        }
    }

    private fun listModels(cursor: String?) {
        request("model/list", obj("limit" to 100, "cursor" to cursor), onError = { problem ->
            if (resumeThreadId != null) resumeThread(resumeThreadId) else end(problem)
        }) { result ->
            for (entry in result.optJSONArray("data").objects()) {
                val id = entry.value("model") ?: entry.value("id") ?: continue
                if (entry.optBoolean("hidden")) continue
                val efforts = entry.optJSONArray("supportedReasoningEfforts").objects().mapNotNull {
                    val value = it.value("reasoningEffort") ?: return@mapNotNull null
                    val label = if (value == "xhigh") "Extra high" else value.replaceFirstChar(Char::uppercase)
                    ChatChoice(value, label, it.optString("description"))
                }
                models[id] = ModelOption(ChatChoice(id, entry.value("displayName") ?: id, entry.optString("description")),
                    entry.value("defaultReasoningEffort"), efforts)
            }
            val next = result.value("nextCursor")
            if (next != null && modelCursors.add(next)) listModels(next)
            else if (resumeThreadId != null) resumeThread(resumeThreadId)
            else {
                val preferred = models[ORION_CODEX_MODEL]?.efforts?.any { it.value == ORION_CODEX_EFFORT } == true
                if (!preferred) notice("GPT-6.2 Sol High is unavailable. Check the model before sending.")
                startThread(ORION_CODEX_MODEL.takeIf { preferred }, restrict = false)
            }
        }
    }

    private fun showModelSettings(model: String?, effort: String?) {
        val catalog = models[model]
        val choices = buildList {
            if (models.isNotEmpty()) add(ChatSetting("model", "Model", "model", model, models.values.map { it.choice }))
            if (catalog != null && catalog.efforts.isNotEmpty()) {
                add(ChatSetting("effort", "Reasoning effort", "thought_level", effort, catalog.efforts))
            }
            if (workspaceTools != null) {
                add(ChatSetting(
                    id = "sandbox",
                    label = "Workspace access",
                    category = "mode",
                    current = when {
                        fullAccess -> "dangerFullAccess"
                        workspaceWritable -> "workspaceWrite"
                        else -> "readOnly"
                    },
                    choices = listOf(
                        ChatChoice("workspaceWrite", "Workspace writes", "Allow editing files and running approved commands inside the project."),
                        ChatChoice("dangerFullAccess", "Full access", "Bypass permissions: runs commands and edits files without asking or sandbox limits."),
                        ChatChoice("readOnly", "Read-only", "Restrict Codex tools to reading files without edits or shell commands."),
                    ),
                ))
            }
        }
        mutable.value = state.value.copy(settings = choices, model = catalog?.choice?.label ?: model,
            effort = catalog?.efforts?.firstOrNull { it.value == effort }?.label ?: effort)
    }

    @Synchronized override fun setOption(id: String, value: String) {
        if (closed || active != null || thread == null) return
        val option = state.value.settings.firstOrNull { it.id == id } ?: return
        if (option.current == value || option.choices.none { it.value == value }) return
        when (id) {
            "model" -> {
                selectedModel = value
                selectedEffort = models[value]?.defaultEffort
                modelSettingsChanged = true
            }
            "effort" -> {
                selectedEffort = value
                modelSettingsChanged = true
            }
            "sandbox" -> {
                fullAccess = value == "dangerFullAccess"
                workspaceWritable = value == "workspaceWrite" || fullAccess
            }
        }
        showModelSettings(selectedModel, selectedEffort)
    }

    private fun startThread(model: String?, restrict: Boolean) {
        val params = obj("cwd" to workspace, "model" to model, "approvalsReviewer" to "user")
        // Choosing a project grants workspace writes in Orion. The provider can still return read-only.
        val requestWorkspaceWrites = restrict || workspaceTools != null
        if (requestWorkspaceWrites) params.put("sandbox", "workspace-write")
        if (workspaceTools != null) {
            params.put("dynamicTools", OrionWorkspaceTools.specifications().also { tools ->
                if (workspaceTools.control != null) tools.put(OrionWorkspaceTools.controlSpecification(com.legion.orion.rebuild.ui.shell.AppControl.lines()))
            })
            params.put("developerInstructions", "This session runs in Orion's Ubuntu on Android. Use orion_list_files, " +
                "orion_read_file, and orion_write_file for project files. Use orion_run_command for build, test, Git, " +
                "and install commands. The standard Linux command sandbox may fail to start under Android's guest runtime. " +
                "To run a server or anything that must keep going, use orionctl jobs.start \"COMMAND\"; processes left in the background with & or nohup end with the command. " +
                "Orion asks for one-time approval for each command and returns its actual output. Respect a denial." +
                if (workspaceTools.control != null) " You are Orion's own assistant: use the orion tool for anything in the app or on the phone. It needs no approval " +
                    "and no help command. Prefer one call with several commands, then answer in one or two sentences." else "")
        }
        request("thread/start", params) { result ->
            val sandbox = result.optJSONObject("sandbox")?.value("type")
            when (sandbox) {
                "readOnly", "workspaceWrite" -> connectThread(result, model, sandbox)
                "externalSandbox", "dangerFullAccess" -> if (!requestWorkspaceWrites) startThread(model, restrict = true)
                    else end("Codex could not start with a workspace sandbox. Check the guest’s Codex configuration.")
                else -> end("Codex did not confirm a supported sandbox. Check the guest’s Codex configuration.")
            }
        }
    }

    private fun resumeThread(id: String) {
        val failResume: (String) -> Unit = { end("Could not resume this Codex chat. $it") }
        request("thread/read", obj("threadId" to id, "includeTurns" to false), onError = failResume) read@{ result ->
            val saved = result.optJSONObject("thread")
            if (saved == null || saved.value("id") != id || !sameCodexFolder(saved, workspace)) {
                failResume("The saved chat does not belong to this project folder.")
                return@read
            }
            if (saved.optJSONObject("status")?.value("type") == "active") {
                failResume("Wait for the active turn to finish before reopening the chat.")
                return@read
            }
            val paginated = saved.value("historyMode") == "paginated"
            val params = obj("threadId" to id, "approvalsReviewer" to "user", "sandbox" to "workspace-write",
                "excludeTurns" to paginated.takeIf { it })
            request("thread/resume", params, onError = failResume) resume@{ resumed ->
                val conversation = resumed.optJSONObject("thread")
                if (conversation == null || conversation.value("id") != id || !sameCodexFolder(conversation, workspace)) {
                    failResume("Codex returned a different chat or project folder.")
                    return@resume
                }
                val sandbox = resumed.optJSONObject("sandbox")?.value("type")
                if (sandbox != "readOnly" && sandbox != "workspaceWrite") {
                    failResume("Codex did not confirm a supported sandbox.")
                    return@resume
                }
                if (paginated) {
                    collectTurns(id, null, mutableListOf(), mutableSetOf(), failResume) { items ->
                        restoreItems(items)
                        connectThread(resumed, defaultModel = null, sandbox = sandbox)
                    }
                } else {
                    restoreItems(decodeTurns(conversation.optJSONArray("turns")))
                    connectThread(resumed, defaultModel = null, sandbox = sandbox)
                }
            }
        }
    }

    private fun connectThread(result: JSONObject, defaultModel: String?, sandbox: String) {
        val id = result.getJSONObject("thread").value("id")
        if (id == null) {
            end("Codex did not return an identifier for this chat.")
            return
        }
        thread = id
        workspaceWritable = sandbox == "workspaceWrite"
        selectedModel = result.value("model") ?: defaultModel
        selectedEffort = result.value("reasoningEffort") ?: models[selectedModel]?.defaultEffort
        if (resumeThreadId == null && selectedModel == ORION_CODEX_MODEL &&
            models[ORION_CODEX_MODEL]?.efforts?.any { it.value == ORION_CODEX_EFFORT } == true) {
            selectedEffort = ORION_CODEX_EFFORT
            // Send both fields even when the current provider default agrees with our preference.
            modelSettingsChanged = true
        }
        showModelSettings(selectedModel, selectedEffort)
        for (option in if (resumeThreadId == null) listOf("model", "effort", "sandbox") else listOf("sandbox"))
            defaults[option]?.let { setOption(option, it) }
        onThreadIdentified(id)
        mutable.value = state.value.copy(connected = true)
        if (workspaceTools != null && !workspaceWritable) notice("Codex opened this project in read-only mode.")
        drain()
    }

    private fun collectTurns(
        id: String,
        cursor: String?,
        items: MutableList<ChatItem>,
        cursors: MutableSet<String>,
        onError: (String) -> Unit,
        onComplete: (List<ChatItem>) -> Unit,
    ) {
        val params = obj("threadId" to id, "cursor" to cursor, "limit" to 30,
            "sortDirection" to "asc", "itemsView" to "full")
        request("thread/turns/list", params, onError) { page ->
            items.addAll(decodeTurns(page.optJSONArray("data")))
            val next = page.value("nextCursor")
            when {
                next == null -> onComplete(items)
                cursors.add(next) -> collectTurns(id, next, items, cursors, onError, onComplete)
                else -> onError("Codex returned a repeated history cursor.")
            }
        }
    }

    private fun decodeTurns(turns: JSONArray?): List<ChatItem> = turns.objects().flatMap { savedTurn ->
        val turnId = savedTurn.value("id") ?: return@flatMap emptyList()
        savedTurn.optJSONArray("items").objects().mapNotNull { raw ->
            val rawId = raw.value("id") ?: return@mapNotNull null
            val key = itemKey(rawId, turnId)
            if (raw.value("type") == "userMessage") {
                val content = raw.optJSONArray("content").objects()
                val text = content.mapNotNull { if (it.value("type") == "text") it.value("text") else null }
                    .joinToString("\n")
                text.ifBlank { if (content.isEmpty()) "" else "Attachment" }.takeIf(String::isNotBlank)
                    ?.let { UserMessage(key, it) }
            } else decodeItem(raw, key, done = true)
        }
    }

    private fun restoreItems(restored: List<ChatItem>) {
        if (restored.isNotEmpty()) {
            val queued = state.value.items.filter { it is UserMessage && it.queued }
            mutable.value = state.value.copy(items = restored + queued)
        }
    }

    @Synchronized override fun sendWithMedia(text: String, mediaFiles: List<File>): Boolean {
        if (closed || (text.isBlank() && mediaFiles.isEmpty())) return false
        val resolved = text.trim().ifEmpty { "Inspect the attached media." }
        val msg = UserMessage("user-${++sequence}", resolved, queued = active != null || thread == null)
        val entry = QueuedTurn(msg, mediaFiles)
        queue.addLast(entry)
        if (msg.queued) mutable.value = state.value.withQueued(msg)
        drain()
        return true
    }

    private fun drain() {
        if (closed || active != null || thread == null) return
        val entry = queue.removeFirstOrNull() ?: return
        val msg = entry.message
        active = entry
        turn = null
        stopRequested = false
        interruptSent = false
        mutable.value = state.value.startTurn(msg)
        events.turnStarted(msg.text.lineSequence().first().take(120))
        val inputArray = JSONArray()
        entry.mediaFiles.forEach { file ->
            if (file.isFile && file.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp")) {
                inputArray.put(obj("type" to "localImage", "path" to file.absolutePath))
            }
        }
        inputArray.put(obj("type" to "text", "text" to msg.text, "text_elements" to JSONArray()))
        val turnParams = obj(
            "threadId" to thread,
            "input" to inputArray,
            "model" to selectedModel.takeIf { modelSettingsChanged },
            "effort" to selectedEffort.takeIf { modelSettingsChanged },
        )
        if (fullAccess) {
            turnParams.put("approvalPolicy", "never")
            turnParams.put("sandboxPolicy", obj("type" to "dangerFullAccess"))
        }
        request("turn/start", turnParams, onError = { problem ->
            if (active === entry) finish(failure = problem)
        }) { result -> if (active === entry) identifyTurn(result.getJSONObject("turn").getString("id")) }
    }

    @Synchronized override fun cancel() {
        queue.clear()
        mutable.value = state.value.clearWaiting()
        interruptCurrent()
    }

    @Synchronized override fun editQueued(key: String, text: String): Boolean {
        val idx = queue.indexOfFirst { it.message.key == key }
        val value = text.trim()
        if (idx < 0 || value.isEmpty()) return false
        val updated = queue[idx].message.copy(text = value)
        queue[idx] = queue[idx].copy(message = updated)
        mutable.value = state.value.withQueued(updated)
        return true
    }

    @Synchronized override fun sendNow(request: QueuePromotion): Boolean {
        if (!queue.promote(request, state.value) { it.message }) return false
        mutable.value = state.value.copy(nextMessageKey = request.message.key)
        if (active != null) interruptCurrent() else drain()
        return true
    }

    private fun interruptCurrent() {
        if (active == null) return
        stopRequested = true
        cancelWorkspaceCalls()
        approvals.keys.toList().forEach { choose(it, "decline") }
        interrupt()
    }

    private fun identifyTurn(id: String) {
        if (turn != null && turn != id) return
        turn = id
        interrupt()
    }

    private fun interrupt() {
        val id = turn ?: return
        if (!stopRequested || interruptSent) return
        interruptSent = true
        request("turn/interrupt", obj("threadId" to thread, "turnId" to id), onError = { problem ->
            if (turn == id) {
                interruptSent = false
                mutable.value = state.value.copy(nextMessageKey = null)
                notice("Could not stop this turn. $problem", true)
            }
        }) {}
    }

    @Synchronized private fun receive(message: JSONObject) {
        if (closed) return
        val method = message.value("method")
        if (method == null) { responses.remove(message.optInt("id"))?.invoke(message); return }
        val params = message.optJSONObject("params") ?: JSONObject()
        if (message.has("id")) { serverRequest(message.get("id"), method, params); return }
        if (thread == null || params.value("threadId") != thread) return
        if (method == "serverRequest/resolved") {
            approvals.values.find { it.id == params.opt("requestId") }?.let { settle(it, "cancelled") }
            return
        }
        if (active == null) return
        val payloadTurn = params.optJSONObject("turn")
        val id = params.value("turnId") ?: payloadTurn?.value("id") ?: return
        if (id == lastTurn) return
        if (turn == null && method == "turn/started") identifyTurn(id)
        if (turn != id) return
        when (method) {
            "item/agentMessage/delta" -> {
                val key = itemKey(params.value("itemId") ?: return)
                val previous = (item(key) as? AgentText)?.text.orEmpty()
                upsert(AgentText(key, previous + params.optString("delta"), thought = false))
            }
            "item/reasoning/delta", "item/reasoning/summaryTextDelta" -> {
                val key = "thought-" + itemKey(params.value("itemId") ?: "reasoning")
                val previous = (item(key) as? AgentText)?.text.orEmpty()
                upsert(AgentText(key, previous + params.optString("delta"), thought = true))
            }
            "item/commandExecution/outputDelta" -> {
                val key = itemKey(params.value("itemId") ?: return)
                val existing = item(key) as? ToolItem ?: return
                val nextOut = (existing.output + params.optString("delta")).takeLast(6_000)
                upsert(existing.copy(output = nextOut))
            }
            "item/started", "item/completed" -> params.optJSONObject("item")?.let { renderItem(it, method == "item/completed") }
            "turn/plan/updated" -> upsert(PlanItem("plan-$id", params.optJSONArray("plan").objects().map {
                it.optString("step") to if (it.optString("status") == "inProgress") "in_progress" else it.optString("status")
            }))
            "error" -> if (params.optBoolean("willRetry")) notice(params.optJSONObject("error")?.value("message") ?: "Codex is retrying the request.")
            "turn/completed" -> when (payloadTurn?.value("status")) {
                "completed" -> finish()
                "interrupted" -> finish(stopped = true)
                "failed" -> finish(failure = payloadTurn.optJSONObject("error")?.value("message") ?: "Codex could not finish this turn.")
            }
        }
    }

    private fun renderItem(raw: JSONObject, done: Boolean) {
        val rawId = raw.value("id") ?: return
        val key = itemKey(rawId)
        decodeItem(raw, key, done, (item(key) as? ToolItem)?.output.orEmpty())?.let(::upsert)
    }

    private fun decodeItem(raw: JSONObject, key: String, done: Boolean, streamedOutput: String = ""): ChatItem? {
        val type = raw.value("type") ?: return null
        val status = when (raw.value("status")) {
            "declined", "failed" -> "failed"
            "completed" -> "completed"
            else -> if (done) "completed" else "pending"
        }
        return when (type) {
            "agentMessage" -> raw.value("text")?.let { AgentText(key, it, false) }
            "reasoning" -> {
                val thought = raw.optJSONArray("summary")?.let { summary ->
                    (0 until summary.length()).mapNotNull { index ->
                        when (val segment = summary.opt(index)) {
                            is String -> segment.takeIf(String::isNotBlank)
                            is JSONObject -> segment.value("text")
                            else -> null
                        }
                    }.joinToString("\n").takeIf(String::isNotBlank)
                } ?: raw.value("text")
                thought?.let { AgentText("thought-$key", it, thought = true) }
            }
            "commandExecution" -> {
                val detail = if (done && raw.optInt("exitCode") == 182) {
                    "Codex could not start this command in its Linux sandbox. Orion's project command tool can request approval."
                } else listOfNotNull(raw.value("command"), raw.value("cwd")?.let { "in $it" }).joinToString("\n")
                val out = raw.value("aggregatedOutput") ?: raw.value("output") ?: streamedOutput
                ToolItem(key, raw.value("command") ?: "Shell command", "execute", status, detail, output = out.take(6_000))
            }
            "fileChange" -> {
                val parsedFiles = raw.optJSONArray("changes").objects().mapNotNull { c ->
                    val path = c.value("path") ?: return@mapNotNull null
                    val diff = c.value("diff").orEmpty()
                    val (addN, remN) = countUnifiedDiffLines(diff)
                    ToolFileChange(path, c.value("kind") ?: "update", diff, addN, remN)
                }
                val totalAdded = parsedFiles.sumOf { it.added }
                val totalRemoved = parsedFiles.sumOf { it.removed }
                val combinedDiff = parsedFiles.mapNotNull { f -> f.diff.takeIf(String::isNotBlank) }.joinToString("\n").take(6_000)
                val title = if (parsedFiles.size == 1) "Edit ${parsedFiles.first().path.substringAfterLast('/')}"
                    else if (parsedFiles.isNotEmpty()) "Edited ${parsedFiles.size} files" else "File changes"
                ToolItem(
                    key = key,
                    title = title,
                    kind = "edit",
                    status = status,
                    detail = parsedFiles.joinToString("\n") { it.path },
                    added = totalAdded,
                    removed = totalRemoved,
                    diff = combinedDiff,
                    files = parsedFiles,
                )
            }
            "mcpToolCall", "dynamicToolCall" -> {
                val toolName = raw.value("tool") ?: "Tool call"
                val inferredKind = when {
                    toolName.contains("read", true) || toolName.contains("list", true) -> "read"
                    toolName.contains("write", true) || toolName.contains("edit", true) || toolName.contains("patch", true) -> "edit"
                    toolName.contains("search", true) || toolName.contains("grep", true) || toolName.contains("find", true) -> "search"
                    toolName.contains("command", true) || toolName.contains("exec", true) || toolName.contains("bash", true) -> "execute"
                    else -> "other"
                }
                val args = raw.optJSONObject("arguments") ?: raw.value("arguments")?.let { runCatching { JSONObject(it) }.getOrNull() }
                val named = OrionWorkspaceTools.stepTitle(toolName, args)
                val argsText = if (named != null) named else raw.opt("arguments")?.toString()?.take(600).orEmpty()
                val resText = raw.optJSONArray("contentItems")?.objects()?.mapNotNull { it.value("text") }?.joinToString("\n")?.take(4_000)
                    ?: raw.opt("result")?.toString()?.take(4_000)
                    ?: raw.optJSONObject("error")?.value("message")
                    ?: raw.value("id")?.let(toolOutputs::get)
                    ?: streamedOutput
                val failed = done && raw.has("success") && !raw.optBoolean("success", true)
                ToolItem(key, named ?: toolName, if (toolName == OrionWorkspaceTools.CONTROL) "control" else inferredKind,
                    if (failed) "failed" else status, detail = argsText, output = resText)
            }
            "webSearch" -> ToolItem(key, raw.value("query") ?: "Web search", "search", status, detail = raw.value("query").orEmpty())
            else -> null
        }
    }

    private fun serverRequest(id: Any, method: String, params: JSONObject) {
        val ourTurn = active != null && thread != null && params.value("threadId") == thread && params.value("turnId") == turn && !stopRequested
        if (method == "item/tool/call") {
            workspaceToolCall(id, params, ourTurn)
            return
        }
        val kind = params.value("kind") ?: "command"
        val command = params.value("command")
        val change = params.value("itemId")?.let(::itemKey)?.let(::item) as? ToolItem
        val network = params.optJSONObject("networkApprovalContext")?.let { "${it.optString("protocol")} ${it.optString("host")}" }
        val title = when {
            method == "item/commandExecution/requestApproval" && kind in setOf("command", "humanCommand") && command != null ->
                params.value("reason") ?: listOfNotNull(command, params.value("cwd"), network).joinToString("\n")
            method == "item/fileChange/requestApproval" && params.value("grantRoot") == null && !change?.detail.isNullOrBlank() ->
                listOfNotNull("Allow this file change?", change?.detail, params.value("reason")).joinToString("\n")
            else -> null
        }
        val detail = if (command != null && params.value("reason") != null)
            listOfNotNull(command, params.value("cwd")?.let { "in $it" }, network).joinToString("\n") else ""
        if (ourTurn && title != null) {
            if (fullAccess) {
                emit(obj("id" to id, "result" to obj("decision" to "accept")))
                return
            }
            requestApproval(id, title, if (method == "item/commandExecution/requestApproval") detail else "") { choice -> emit(obj("id" to id, "result" to obj("decision" to choice))) }
            return
        }
        val declined = when (method) {
            "item/commandExecution/requestApproval", "item/fileChange/requestApproval" -> obj("decision" to "decline")
            "item/permissions/requestApproval" -> obj("permissions" to JSONObject(), "scope" to "turn")
            "mcpServer/elicitation/request" -> obj("action" to "decline", "content" to JSONObject.NULL, "_meta" to JSONObject.NULL)
            "item/tool/requestUserInput" -> obj("answers" to JSONObject())
            else -> null
        }
        if (declined != null) emit(obj("id" to id, "result" to declined))
        else emit(obj("id" to id, "error" to obj("code" to -32601, "message" to "Orion does not support this request.")))
        if (ourTurn) notice("Codex requested $method. Orion could not review this request and declined it.", true)
    }

    private fun workspaceToolCall(id: Any, params: JSONObject, ourTurn: Boolean) {
        val tools = workspaceTools
        val name = params.value("tool")
        params.value("callId")?.let { toolCalls[id.toString()] = it }
        val args = params.optJSONObject("arguments")
        if (!ourTurn || tools == null || args == null || name == null || params.value("namespace") != null) {
            replyToWorkspaceTool(id, false, "This tool is unavailable for the current turn.")
            return
        }
        if (name == OrionWorkspaceTools.CONTROL) {
            launchWorkspaceCall(id) { tools.control(args) }
            return
        }
        if (name != OrionWorkspaceTools.EXECUTE) {
            val writable = workspaceWritable
            launchWorkspaceCall(id) { true to tools.fileOperation(name, args, writable) }
            return
        }
        if (!workspaceWritable) {
            replyToWorkspaceTool(id, false, "This Codex session is read-only.")
            return
        }
        val argv = try { tools.arguments(args) } catch (error: IllegalArgumentException) {
            replyToWorkspaceTool(id, false, error.message ?: "Invalid command.")
            return
        } catch (error: IllegalStateException) {
            replyToWorkspaceTool(id, false, error.message ?: "Invalid command.")
            return
        }
        if (fullAccess || tools.automatic(argv)) {
            launchWorkspaceCall(id) {
                val result = tools.execute(argv)
                (result.exitCode == 0) to "Exit ${result.exitCode}\n${result.output}"
            }
            return
        }
        requestApproval(id, "Run in Orion Ubuntu · $workspace\n${OrionWorkspaceTools.readable(argv)}\nThis command can access the Ubuntu environment.") { choice ->
            if (choice != "accept") replyToWorkspaceTool(id, false, "The user declined this command.")
            else launchWorkspaceCall(id) {
                val result = tools.execute(argv)
                (result.exitCode == 0) to "Exit ${result.exitCode}\n${result.output}"
            }
        }
    }

    private fun launchWorkspaceCall(id: Any, work: suspend () -> Pair<Boolean, String>) {
        val requestTurn = turn
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val (success, output) = try { work() } catch (error: CancellationException) { throw error }
            catch (error: Exception) { false to (error.message ?: "Orion could not finish the tool call.") }
            synchronized(this@CodexAppChat) {
                if (!closed && !stopRequested && turn == requestTurn) replyToWorkspaceTool(id, success, output)
            }
        }
        workspaceCalls.add(job)
        job.invokeOnCompletion { synchronized(this) { workspaceCalls.remove(job) } }
        job.start()
    }

    private fun cancelWorkspaceCalls() {
        workspaceCalls.toList().forEach { it.cancel() }
    }

    /** What each tool call answered. Codex does not repeat it, and a step without its result explains nothing. */
    private val toolCalls = HashMap<String, String>()
    private val toolOutputs = HashMap<String, String>()

    private fun replyToWorkspaceTool(id: Any, success: Boolean, output: String) {
        toolCalls.remove(id.toString())?.let { call ->
            toolOutputs[call] = output.take(4_000)
            (item(itemKey(call)) as? ToolItem)?.takeIf { it.output.isBlank() }?.let { upsert(it.copy(output = output.take(4_000))) }
        }
        emit(obj("id" to id, "result" to obj("success" to success,
            "contentItems" to JSONArray().put(obj("type" to "inputText", "text" to output)))))
    }

    private fun requestApproval(id: Any, title: String, detail: String = "", answer: (String) -> Unit) {
        val key = "approval-${++sequence}"
        val card = PermissionItem(key, title, listOf(PermissionOption("accept", "Allow once", "allow_once"),
            PermissionOption("decline", "Deny", "reject_once")), detail = detail)
        approvals[key] = Approval(id, card, answer)
        upsert(card)
        if (approvals.size == 1) publishApproval()
    }

    @Synchronized override fun choose(itemKey: String, optionId: String) {
        val approval = approvals[itemKey] ?: return
        if (approval.item.options.none { it.id == optionId }) return
        approval.answer(optionId)
        settle(approval, optionId)
    }

    private fun settle(a: Approval, decision: String) {
        val first = approvals.keys.firstOrNull() == a.item.key
        approvals.remove(a.item.key)
        upsert(a.item.copy(chosen = decision))
        if (first) { events.permissionSettled(); publishApproval() }
    }

    private fun publishApproval() {
        val first = approvals.values.firstOrNull()?.item ?: return
        // The exact command comes first: this can be approved from a notification that only shows the start.
        events.needsPermission(listOf(first.detail, first.title).filter(String::isNotBlank).joinToString("\n"), { choose(first.key, "accept") }, { choose(first.key, "decline") })
    }

    private fun finish(stopped: Boolean = false, failure: String? = null) {
        val entry = active ?: return
        val msg = entry.message
        clearApprovals()
        cancelWorkspaceCalls()
        val summary = state.value.turnSummary(msg.key, stopped, failure)
        if (stopped || failure != null) notice(failure ?: "Stopped", error = failure != null)
        active = null
        lastTurn = turn
        turn = null
        mutable.value = state.value.finishTurn(stopped = stopped, failed = failure != null)
        events.turnEnded(summary, failure != null)
        drain()
    }

    private fun clearApprovals() {
        if (approvals.isEmpty()) return
        val stale = approvals.values.toList()
        approvals.clear()
        stale.forEach { upsert(it.item.copy(chosen = "cancelled")) }
        events.permissionSettled()
    }

    @Synchronized override fun close() = end(null)

    @Synchronized private fun end(problem: String?) {
        if (closed) return
        closed = true
        queue.clear()
        responses.clear()
        clearApprovals()
        cancelWorkspaceCalls()
        if (active != null) events.turnEnded(problem ?: "Stopped", problem != null)
        active = null
        if (problem != null) notice(problem, true)
        mutable.value = state.value.disconnected(unexpected = problem != null)
        outbound.close()
        child?.destroy()
    }

    private fun request(method: String, params: JSONObject, onError: (String) -> Unit = { end(it) }, answered: (JSONObject) -> Unit) {
        val id = ++sequence
        responses[id] = { response ->
            val error = response.optJSONObject("error")
            if (error != null) onError(error.value("message") ?: "Codex rejected $method.")
            else answered(response.getJSONObject("result"))
        }
        emit(obj("id" to id, "method" to method, "params" to params))
    }

    private fun emit(message: JSONObject) { outbound.trySend(message.toString()) }
    private fun itemKey(providerId: String, turnId: String? = turn) = "item-$turnId-$providerId"
    private fun item(key: String) = state.value.items.find { it.key == key }
    private fun notice(message: String, error: Boolean = false) {
        // A weak connection retries many times. Saying it once is enough.
        if (!error && (state.value.items.lastOrNull() as? ChatNotice)?.let { !it.error && it.text == message } == true) return
        upsert(ChatNotice("notice-${++sequence}", message, error))
    }
    private fun upsert(item: ChatItem) {
        val items = state.value.items
        val index = items.indexOfFirst { it.key == item.key }
        mutable.value = state.value.copy(items = if (index < 0) items + item else items.toMutableList().apply { set(index, item) })
    }


}

/** Lists the same user conversations the Codex terminal picker shows with --include-non-interactive. */
internal suspend fun listCodexSessions(
    launch: suspend (List<String>) -> Process,
    workspace: String,
): List<AgentConversation> = coroutineScope {
    val process = launch(CODEX_APP_SERVER_COMMAND)
    val timeout = this.launch(Dispatchers.IO) {
        delay(15_000)
        process.destroy()
    }
    val stderr = this.launch(Dispatchers.IO) {
        runCatching { process.errorStream.bufferedReader().use { input -> while (input.readLine() != null) Unit } }
    }
    try {
        runInterruptible(Dispatchers.IO) {
            // Closing the process in finally releases both streams after cancellation or a server failure.
            val output = process.outputStream.bufferedWriter(Charsets.UTF_8)
            val input = process.inputStream.bufferedReader(Charsets.UTF_8)
            output.writeCodexMessage(obj("id" to 1, "method" to "initialize", "params" to codexInitializeParams()))
            input.readCodexResponse(1)
            output.writeCodexMessage(obj("method" to "initialized"))

            val sessions = linkedMapOf<String, AgentConversation>()
            val seenCursors = mutableSetOf<String>()
            var requestId = 1
            var cursor: String? = null
            do {
                val params = obj(
                    "cwd" to workspace,
                    "sortKey" to "updated_at",
                    "limit" to 100,
                    "cursor" to cursor,
                    "sourceKinds" to JSONArray(listOf("cli", "vscode", "exec", "appServer")),
                )
                output.writeCodexMessage(obj("id" to ++requestId, "method" to "thread/list", "params" to params))
                val page = input.readCodexResponse(requestId)
                for (entry in page.optJSONArray("data").objects()) {
                    val id = Agent.Codex.conversationId(entry.value("id")) ?: continue
                    if (!sameCodexFolder(entry, workspace) || entry.optBoolean("ephemeral")) continue
                    val title = (entry.value("name") ?: entry.value("preview")).orEmpty()
                        .lineSequence().firstOrNull { it.isNotBlank() }?.take(120) ?: "Untitled conversation"
                    sessions[id] = AgentConversation(id, title, entry.optLong("updatedAt") * 1_000L)
                }
                cursor = page.value("nextCursor")
            } while (cursor != null && seenCursors.add(cursor))
            sessions.values.sortedByDescending { it.updatedAt }
        }
    } finally {
        timeout.cancel()
        process.destroy()
        stderr.cancel()
    }
}

private val CODEX_APP_SERVER_COMMAND = listOf("codex", "--no-daemon", "app-server", "--listen", "stdio://")

private fun codexInitializeParams(experimental: Boolean = false) = obj(
    "clientInfo" to obj("name" to "orion", "title" to "Orion", "version" to "0.1.0"),
    "capabilities" to if (experimental) obj("experimentalApi" to true) else null,
)

private fun BufferedWriter.writeCodexMessage(message: JSONObject) {
    write(message.toString())
    newLine()
    flush()
}

private fun BufferedReader.readCodexResponse(id: Int): JSONObject {
    while (true) {
        val line = readLine() ?: throw IOException("Codex closed the connection while loading saved conversations.")
        if (line.isBlank()) continue
        val reply = JSONObject(line)
        if (reply.has("method") || reply.optInt("id") != id) continue
        val error = reply.optJSONObject("error")
        if (error != null) throw IOException(error.value("message") ?: "Codex could not list saved conversations.")
        return reply.getJSONObject("result")
    }
}

private fun sameCodexFolder(thread: JSONObject, workspace: String) =
    thread.value("cwd")?.trimEnd('/') == workspace.trimEnd('/')

private fun JSONObject.value(key: String) = if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun obj(vararg fields: Pair<String, Any?>) = JSONObject().apply {
    fields.forEach { (key, value) -> if (value != null) put(key, value) }
}


internal const val ORION_CODEX_MODEL = "gpt-6.2-sol"
internal const val ORION_CODEX_EFFORT = "high"
