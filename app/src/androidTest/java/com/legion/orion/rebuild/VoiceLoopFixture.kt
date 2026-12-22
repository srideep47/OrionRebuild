package com.legion.orion.rebuild

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*
import org.json.JSONObject

private const val THREAD = "orbit-voice-loop"
private const val PROJECT = "orbit-voice-project"
internal fun voiceLoopKey(config: CustomAgentConfig) =
    customSessionKey(THREAD, config.endpoint, config.model, PROJECT)

/** Real review, composer and HTTP client. Optional production window with an isolated loopback connection. */
internal suspend fun exerciseVoiceLoop(panel: ComposeView, sandbox: Context, config: CustomAgentConfig,
                                       history: AgentTranscriptStore, requests: List<String>, production: Boolean) {
    val host = panel.context as MainActivity
    val store = ShellStore.get(host)
    val before = store.state.value
    check(before.jobs.none { it.active } && before.windows.any { "Orbit" in it.title })
    check(before.windows.none { it.open && it.ui["min"] != "1" })
    val model = WorkspaceViewModel.load(host.application)
    withContext(Dispatchers.Main) {
        val prefs = DesktopPrefs(sandbox)
        prefs.unlockAgent()
        check(prefs.saveCustomAgent(config, 0))
        check(prefs.updateAssistantProvider("Orion"))
        val thread = if (production) java.util.UUID.randomUUID().toString() else THREAD
        check(prefs.selectAssistant("Orion", thread))
        val project = if (production) {
            val orbit = before.windows.first { "Orbit" in it.title && it.projectId != null }
            model.state.value.projects.single { it.id == orbit.projectId }
        } else com.legion.orion.rebuild.workspace.Project(PROJECT, "Orbit", host.cacheDir)
        val workspace = model.state.value.copy(projects = listOf(project))
        val window = ShellWindow(thread, WindowType.Agent, project.id, "Orbit voice", ui = mapOf(
            ASSISTANT_ORIGIN to "1", "provider" to "Orion", "customProject" to project.id))
        val shell = ShellState(windows = listOf(window), activeId = THREAD)
        val origin = prefs.draftDestination(shell)
        check(origin.window == thread && origin.project == project.id && origin.endpoint == config.endpoint)
        val typed = "Typed marker"
        val drafts = AssistantDrafts(mutableStateOf(typed))
        val input = LiveInput(origin)
        input.capture("Orbit request")!!()
        val key = customSessionKey(thread, config.endpoint, config.model, project.id)
        val editor = if (production) model.assistantDraft(window, config, project) else null
        var ready by mutableStateOf(false)
        var visible by mutableStateOf(true)
        val reopened = CompletableDeferred<Unit>()
        val windows = AssistantWindows(store, this) { null }
        var sheet by mutableStateOf(false)
        var reviewing by mutableStateOf(true)
        var staged by mutableStateOf("")
        val send = CompletableDeferred<Unit>()
        val stop = CompletableDeferred<Unit>()
        val retry = CompletableDeferred<Unit>()
        val reopen = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val previous = host.reviewVoiceDraft
        host.reviewVoiceDraft = { draft, choice ->
            drafts.reviewLive(draft, origin, choice) { sheet = true; true }
        }
        var phase by mutableStateOf("Draft")
        var reply by mutableStateOf("")
        try {
            if (production) {
                store.change { current ->
                    check(current.windows == before.windows && current.jobs == before.jobs)
                    current.copy(windows = current.windows + window)
                }
                while (editor?.loaded != true) delay(50)
                check(editor.canStage && key == model.customSession(thread, config.endpoint, config.model, project).key)
            }
            panel.setContent {
                OrionTheme {
                    Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Orbit voice loop")
                            if (reviewing) LiveReview(host, input.draft, { input.clear(origin) },
                                { reviewing = false; input.finish(false) })
                            if (production && ready) {
                                PillButton(if (visible) "Hide chat" else "Reopen chat", {
                                    visible = !visible
                                    if (visible) reopened.complete(Unit)
                                })
                                if (visible) CustomModelPanel(thread, prefs, model, project.id, {}, {}, {})
                            }
                            if (!production && staged.isNotEmpty()) {
                                Text(staged)
                                Text(reply)
                                when (phase) {
                                    "Draft" -> PillButton("Send reviewed", { send.complete(Unit) })
                                    "Sent" -> PillButton("Close and reopen", { reopen.complete(Unit) })
                                    "Restored" -> PillButton("Start follow-up", { finished.complete(Unit) })
                                    "Busy" -> PillButton("Cancel turn", { stop.complete(Unit) })
                                    "Cancelled" -> PillButton("Retry turn", { retry.complete(Unit) })
                                }
                            }
                        }
                    }
                    if (sheet) SystemAssistantSheet(drafts.current, drafts, { prefs.draftDestination(shell) },
                        { false }, drafts::switch, { _, _ -> false }, shell,
                        workspace, model, prefs,
                        {}, { _, _, _ -> }, { false }, { target, prompt, receipt ->
                            if (target != window || receipt == null || prompt.isEmpty()) false else {
                                staged = prompt
                                if (production) model.stageAssistantDraft(window, config, project, prompt,
                                    receipt, existing = true, selection = prefs)
                                else { receipt(true); true }
                            }
                        }, { _, _, _, _, _ -> false }, {}, {}, {}, {}, {}, windows, {}, { null }, { null }, { false },
                        { sheet = false })
                }
            }
            if (production) {
                while (staged.isEmpty() || drafts.staging) delay(50)
                check(staged == "Orbit request edited" && drafts.current.value.isBlank() && drafts.restorableText() == typed)
                check(!model.stageAssistantDraft(window, config, project, "Must not overwrite",
                    StageReceipt { _, _ -> error("Unexpected receipt") }, existing = true, selection = prefs))
                check(requests.isEmpty())
                ready = true
                val session = model.customSession(thread, config.endpoint, config.model, project)
                reopened.await()
                check(requests.size == 1 && session.state.value.items.map { it.messageText() } == listOf(staged, "Orbit answer"))
                while (requests.size < 3 || session.state.value.busy || store.state.value.jobs.any { it.active }) delay(50)
                check(session.state.value.items.map { it.messageText() } == listOf(staged, "Orbit answer", "Followup", "Retry answer"))
                val saved = withContext(Dispatchers.IO) { AgentTranscriptStore(host.filesDir).read(key) }
                check(saved.map { it.messageText() } == session.state.value.items.map { it.messageText() })
                check(requests.size == 3 && requests.none { it.contains(typed) || it.contains("Must not overwrite") })
                requests.forEachIndexed { index, body ->
                    val request = JSONObject(body)
                    check(!request.has("tools") && !request.has("tool_choice"))
                    val turns = request.getJSONArray("messages")
                    val expected = if (index == 0) listOf(staged) else listOf(staged, "Orbit answer", "Followup")
                    check((0 until turns.length()).map { turns.getJSONObject(it).getString("content") } == expected)
                }
                check(store.state.value.jobs.count { it.windowId == thread } == 3)
                check(drafts.restorableText() == typed)
                check(store.state.value.windows.filterNot { it.id == thread } == before.windows)
                check(store.state.value.jobs.filterNot { it.windowId == thread } == before.jobs)
                return@withContext
            }
            send.await()
            check(requests.isEmpty() && staged == "Orbit request edited" && drafts.restorableText() == typed)
            val client = CustomModelSession(key, history, null)
            client.restore()
            client.turn(config, staged, false)
            check(requests.size == 1)
            val messages = JSONObject(requests.first()).getJSONArray("messages")
            check(messages.getJSONObject(messages.length() - 1).getString("content") == staged)
            reply = client.state.value.items.last().messageText().orEmpty()
            check(reply == "Orbit answer")
            phase = "Sent"
            reopen.await()
            val fresh = CustomModelSession(key, history, null)
            fresh.restore()
            check(fresh.state.value.items.map { it.messageText() } == listOf(staged, reply))
            check(requests.size == 1)
            reply = "Restored " + fresh.state.value.items.last().messageText()
            phase = "Restored"
            finished.await()
            val task = launch { fresh.turn(config, "Follow-up", false) }
            while (requests.size < 2) delay(50)
            phase = "Busy"
            stop.await()
            task.cancelAndJoin()
            val pending = checkNotNull(fresh.state.value.retryPrompt)
            check(pending == "Follow-up" && history.read(key).size == 2)
            phase = "Cancelled"
            retry.await()
            fresh.turn(config, pending, false)
            check(history.read(key).map { it.messageText() } == listOf(staged, "Orbit answer", pending, "Retry answer"))
            check(requests.size == 3 && requests.none { it.contains(typed) })
            for (request in requests.drop(1)) {
                val turns = JSONObject(request).getJSONArray("messages")
                check((0 until turns.length()).map { turns.getJSONObject(it).getString("content") } ==
                    listOf(staged, "Orbit answer", pending))
            }
            check(drafts.restorableText() == typed)
            check(store.state.value.windows == before.windows && store.state.value.jobs == before.jobs)
        } finally {
            host.reviewVoiceDraft = previous
            panel.disposeComposition()
            if (production) {
                store.change { state ->
                    if (state.jobs.any { it.windowId == thread && it.active }) state
                    else state.copy(windows = state.windows.filterNot { it.id == thread },
                        jobs = state.jobs.filterNot { it.windowId == thread })
                }
                // Instrumentation terminates the process. Wait for the queued removal on disk.
                if (store.state.value.windows.none { it.id == thread }) withContext(Dispatchers.IO) {
                    val disk = ShellPersistence(host)
                    withTimeout(5000) {
                        while (disk.load().windows.any { it.id == thread }) delay(50)
                    }
                }
            }
        }
    }
}
