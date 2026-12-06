package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Stdio client for the official Codex app-server v2 protocol. One child owns one new Orion chat. */
internal class CodexAppChat(
    private val scope: CoroutineScope,
    private val workspace: String,
    private val launch: suspend (List<String>) -> Process,
    private val events: ChatEvents,
    private val workspaceTools: OrionWorkspaceTools? = null,
) : NativeAgentChat {
    private val mutable = MutableStateFlow(AgentChatState(Agent.Codex))
    override val state = mutable.asStateFlow()
    private val outbound = Channel<String>(Channel.UNLIMITED)
    private val responses = mutableMapOf<Int, (JSONObject) -> Unit>()
    private val queue = ArrayDeque<UserMessage>()
    private data class Approval(val id: Any, val item: PermissionItem, val answer: (String) -> Unit)
    private val approvals = linkedMapOf<String, Approval>()
    private val workspaceCalls = mutableSetOf<Job>()
    private var workspaceWritable = false
    private var fullAccess = false
    private var child: Process? = null
    private var thread: String? = null
    private var active: UserMessage? = null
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
            val proc = launch(listOf("codex", "--no-daemon", "app-server", "--listen", "stdio://"))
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
        request("initialize", obj("clientInfo" to obj("name" to "orion", "title" to "Orion", "version" to "0.1.0"),
            "capabilities" to workspaceTools?.let { obj("experimentalApi" to true) })) {
            emit(obj("method" to "initialized"))
            listModels(null)
        }
    }

    private fun listModels(cursor: String?) {
        request("model/list", obj("limit" to 100, "cursor" to cursor)) { result ->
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
            else {
                val terra = TERRA in models
                if (!terra) notice("Terra is unavailable in this account’s model catalog. Using the Codex default model.")
                startThread(if (terra) TERRA else null, restrict = false)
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
            params.put("dynamicTools", OrionWorkspaceTools.specifications())
            params.put("developerInstructions", "This session runs in Orion's Ubuntu on Android. Use orion_list_files, " +
                "orion_read_file, and orion_write_file for project files. Use orion_run_command for build, test, Git, " +
                "and install commands. The standard Linux command sandbox may fail to start under Android's guest runtime. " +
                "Orion asks for one-time approval for each command and returns its actual output. Respect a denial.")
        }
        request("thread/start", params) { result ->
            val sandbox = result.optJSONObject("sandbox")?.value("type")
            when (sandbox) {
                "readOnly", "workspaceWrite" -> {
                    workspaceWritable = sandbox == "workspaceWrite"
                    thread = result.getJSONObject("thread").getString("id")
                    mutable.value = state.value.copy(connected = true)
                    selectedModel = result.value("model") ?: model
                    selectedEffort = result.value("reasoningEffort") ?: models[selectedModel]?.defaultEffort
                    showModelSettings(selectedModel, selectedEffort)
                    if (workspaceTools != null && !workspaceWritable) notice("Codex started this project in read-only mode.")
                    drain()
                }
                "externalSandbox", "dangerFullAccess" -> if (!requestWorkspaceWrites) startThread(model, restrict = true)
                    else end("Codex could not start with a workspace sandbox. Check the guest’s Codex configuration.")
                else -> end("Codex did not confirm a supported sandbox. Check the guest’s Codex configuration.")
            }
        }
    }

    @Synchronized override fun send(text: String) {
        if (closed || text.isBlank()) return
        val msg = UserMessage("user-${++sequence}", text.trim(), queued = active != null || thread == null)
        queue.addLast(msg)
        if (msg.queued) upsert(msg)
        drain()
    }

    private fun drain() {
        if (closed || active != null || thread == null) return
        val msg = queue.removeFirstOrNull() ?: return
        active = msg
        turn = null
        stopRequested = false
        interruptSent = false
        mutable.value = state.value.startTurn(msg)
        events.turnStarted(msg.text.lineSequence().first().take(120))
        val input = obj("type" to "text", "text" to msg.text, "text_elements" to JSONArray())
        val turnParams = obj(
            "threadId" to thread,
            "input" to JSONArray().put(input),
            "model" to selectedModel.takeIf { modelSettingsChanged },
            "effort" to selectedEffort.takeIf { modelSettingsChanged },
        )
        if (fullAccess) {
            turnParams.put("approvalPolicy", "never")
            turnParams.put("sandboxPolicy", obj("type" to "dangerFullAccess"))
        }
        request("turn/start", turnParams, onError = { problem ->
            if (active == msg) finish(failure = problem)
        }) { result -> if (active == msg) identifyTurn(result.getJSONObject("turn").getString("id")) }
    }

    @Synchronized override fun cancel() {
        queue.clear()
        mutable.value = state.value.copy(items = state.value.items.filterNot { it is UserMessage && it.queued })
        interruptCurrent()
    }

    @Synchronized override fun editQueued(key: String, text: String): Boolean {
        val message = queue.editQueuedMessage(key, text) ?: return false
        upsert(message)
        return true
    }

    @Synchronized override fun sendNow(key: String) {
        if (!queue.moveQueuedMessageFirst(key)) return
        if (active != null) interruptCurrent() else drain()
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
            if (turn == id) { interruptSent = false; notice("Could not stop this turn. $problem", true) }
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
        val type = raw.value("type") ?: return
        val status = when (raw.value("status")) {
            "declined", "failed" -> "failed"
            "completed" -> "completed"
            else -> if (done) "completed" else "pending"
        }
        when (type) {
            "agentMessage" -> raw.value("text")?.let { upsert(AgentText(key, it, false)) }
            "reasoning" -> {
                val thought = raw.optJSONArray("summary")?.objects()?.mapNotNull { it.value("text") }?.joinToString("\n")
                    ?: raw.optJSONArray("summary")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.joinToString("\n")
                    }
                    ?: raw.value("text")
                if (!thought.isNullOrBlank()) upsert(AgentText("thought-$key", thought, thought = true))
            }
            "commandExecution" -> {
                val existing = item(key) as? ToolItem
                val detail = if (done && raw.optInt("exitCode") == 182) {
                    "Codex could not start this command in its Linux sandbox. Orion's project command tool can request approval."
                } else listOfNotNull(raw.value("command"), raw.value("cwd")?.let { "in $it" }).joinToString("\n")
                val out = raw.value("aggregatedOutput") ?: raw.value("output") ?: existing?.output.orEmpty()
                upsert(ToolItem(key, raw.value("command") ?: "Shell command", "execute", status, detail, output = out.take(6_000)))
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
                upsert(ToolItem(
                    key = key,
                    title = title,
                    kind = "edit",
                    status = status,
                    detail = parsedFiles.joinToString("\n") { it.path },
                    added = totalAdded,
                    removed = totalRemoved,
                    diff = combinedDiff,
                    files = parsedFiles,
                ))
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
                val argsText = raw.opt("arguments")?.toString()?.take(600).orEmpty()
                val resText = raw.opt("result")?.toString()?.take(4_000)
                    ?: raw.optJSONObject("error")?.value("message")
                    ?: ""
                upsert(ToolItem(key, toolName, inferredKind, status, detail = argsText, output = resText))
            }
            "webSearch" -> upsert(ToolItem(key, raw.value("query") ?: "Web search", "search", status, detail = raw.value("query").orEmpty()))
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
                listOfNotNull(command, params.value("cwd"), network, params.value("reason")).joinToString("\n")
            method == "item/fileChange/requestApproval" && params.value("grantRoot") == null && !change?.detail.isNullOrBlank() ->
                listOfNotNull("Allow this file change?", change?.detail, params.value("reason")).joinToString("\n")
            else -> null
        }
        if (ourTurn && title != null) {
            if (fullAccess) {
                emit(obj("id" to id, "result" to obj("decision" to "accept")))
                return
            }
            requestApproval(id, title) { choice -> emit(obj("id" to id, "result" to obj("decision" to choice))) }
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
        val args = params.optJSONObject("arguments")
        if (!ourTurn || tools == null || args == null || name == null || params.value("namespace") != null) {
            replyToWorkspaceTool(id, false, "This tool is unavailable for the current turn.")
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
        if (fullAccess) {
            launchWorkspaceCall(id) {
                val result = tools.execute(argv)
                (result.exitCode == 0) to "Exit ${result.exitCode}\n${result.output}"
            }
            return
        }
        requestApproval(id, "Run in Orion Ubuntu · $workspace\n${JSONArray(argv)}\nThis command can access the Ubuntu environment.") { choice ->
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

    private fun replyToWorkspaceTool(id: Any, success: Boolean, output: String) {
        emit(obj("id" to id, "result" to obj("success" to success,
            "contentItems" to JSONArray().put(obj("type" to "inputText", "text" to output)))))
    }

    private fun requestApproval(id: Any, title: String, answer: (String) -> Unit) {
        val key = "approval-${++sequence}"
        val card = PermissionItem(key, title, listOf(PermissionOption("accept", "Allow once", "allow_once"),
            PermissionOption("decline", "Deny", "reject_once")))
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
        events.needsPermission(first.title, { choose(first.key, "accept") }, { choose(first.key, "decline") })
    }

    private fun finish(stopped: Boolean = false, failure: String? = null) {
        val msg = active ?: return
        clearApprovals()
        cancelWorkspaceCalls()
        val summary = state.value.turnSummary(msg.key, stopped, failure)
        if (stopped || failure != null) notice(failure ?: "Stopped", error = failure != null)
        active = null
        lastTurn = turn
        turn = null
        mutable.value = state.value.copy(working = false)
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
        mutable.value = state.value.copy(connected = false, working = false, ended = true,
            items = state.value.items.filterNot { it is UserMessage && it.queued })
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
    private fun itemKey(providerId: String) = "item-$turn-$providerId"
    private fun item(key: String) = state.value.items.find { it.key == key }
    private fun notice(message: String, error: Boolean = false) = upsert(ChatNotice("notice-${++sequence}", message, error))
    private fun upsert(item: ChatItem) {
        val items = state.value.items
        val index = items.indexOfFirst { it.key == item.key }
        mutable.value = state.value.copy(items = if (index < 0) items + item else items.toMutableList().apply { set(index, item) })
    }

    private fun JSONObject.value(key: String) = if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun obj(vararg fields: Pair<String, Any?>) = JSONObject().apply { fields.forEach { (key, value) -> if (value != null) put(key, value) } }
    private companion object { const val TERRA = "gpt-6.1-terra" }
}
