package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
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
) : NativeAgentChat {
    private val mutable = MutableStateFlow(AgentChatState(Agent.Codex))
    override val state = mutable.asStateFlow()
    private val outbound = Channel<String>(Channel.UNLIMITED)
    private val responses = mutableMapOf<Int, (JSONObject) -> Unit>()
    private val queue = ArrayDeque<UserMessage>()
    private data class Approval(val id: Any, val item: PermissionItem)
    private val approvals = linkedMapOf<String, Approval>()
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
        request("initialize", obj("clientInfo" to obj("name" to "orion", "title" to "Orion", "version" to "0.1.0"))) {
            emit(obj("method" to "initialized"))
            listModels(null)
        }
    }

    private fun listModels(cursor: String?) {
        request("model/list", obj("limit" to 100, "cursor" to cursor)) { result ->
            val terra = result.optJSONArray("data").objects().any { it.value("model") == TERRA || it.value("id") == TERRA }
            val next = result.value("nextCursor")
            if (!terra && next != null && next != cursor) listModels(next)
            else {
                if (!terra) notice("Terra is unavailable in this account’s model catalog. Using the Codex default model.")
                startThread(if (terra) TERRA else null, restrict = false)
            }
        }
    }

    private fun startThread(model: String?, restrict: Boolean) {
        val params = obj("cwd" to workspace, "model" to model, "approvalsReviewer" to "user")
        if (restrict) params.put("sandbox", "workspace-write")
        request("thread/start", params) { result ->
            // Respect an existing read-only guest profile. Never use an unrestricted provider profile for this surface.
            when (result.optJSONObject("sandbox")?.value("type")) {
                "readOnly", "workspaceWrite" -> {
                    thread = result.getJSONObject("thread").getString("id")
                    mutable.value = state.value.copy(connected = true, model = result.value("model"), effort = result.value("reasoningEffort"))
                    drain()
                }
                "externalSandbox", "dangerFullAccess" -> if (!restrict) startThread(model, restrict = true)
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
        request("turn/start", obj("threadId" to thread, "input" to JSONArray().put(input)), onError = { problem ->
            if (active == msg) finish(failure = problem)
        }) { result -> if (active == msg) identifyTurn(result.getJSONObject("turn").getString("id")) }
    }

    @Synchronized override fun cancel() {
        queue.clear()
        mutable.value = state.value.copy(items = state.value.items.filterNot { it is UserMessage && it.queued })
        if (active == null) return
        stopRequested = true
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
        val key = itemKey(raw.value("id") ?: return)
        val type = raw.value("type") ?: return
        val status = when (raw.value("status")) {
            "declined", "failed" -> "failed"
            "completed" -> "completed"
            else -> if (done) "completed" else "pending"
        }
        when (type) {
            "agentMessage" -> raw.value("text")?.let { upsert(AgentText(key, it, false)) }
            "commandExecution" -> upsert(ToolItem(key, raw.value("command") ?: "Shell command", "execute", status))
            "fileChange" -> upsert(ToolItem(key, "File changes", "edit", status,
                raw.optJSONArray("changes").objects().mapNotNull { it.value("path") }.joinToString("\n")))
            "mcpToolCall", "dynamicToolCall" -> upsert(ToolItem(key, raw.value("tool") ?: "Tool call", "other", status))
            "webSearch" -> upsert(ToolItem(key, raw.value("query") ?: "Web search", "search", status))
        }
    }

    private fun serverRequest(id: Any, method: String, params: JSONObject) {
        val ourTurn = active != null && thread != null && params.value("threadId") == thread && params.value("turnId") == turn && !stopRequested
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
            val key = "approval-${++sequence}"
            val card = PermissionItem(key, title, listOf(PermissionOption("accept", "Allow once", "allow_once"), PermissionOption("decline", "Deny", "reject_once")))
            approvals[key] = Approval(id, card)
            upsert(card)
            if (approvals.size == 1) publishApproval()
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

    @Synchronized override fun choose(itemKey: String, optionId: String) {
        val approval = approvals[itemKey] ?: return
        if (approval.item.options.none { it.id == optionId }) return
        emit(obj("id" to approval.id, "result" to obj("decision" to optionId)))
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
