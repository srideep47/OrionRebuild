package com.legion.orion.rebuild

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

/** Production assistant with a synthetic local transcript and no provider client. */
internal fun Instrumentation.runAssistantFindFixture(switches: Boolean = false, rotate: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        val qa = targetContext.packageName == "com.legion.orion.rebuild.honorqa"
        check(qa || Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val before = shell.state.value
        check(before.jobs.none { it.active } && (qa || before.windows.any { "Orbit" in it.title }))
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val model = runBlocking { WorkspaceViewModel.load(host.application) }
        val id = java.util.UUID.randomUUID().toString()
        val thread = ShellWindow(id, WindowType.Agent, null, "Orbit search",
            ui = mapOf("provider" to "Codex", ASSISTANT_ORIGIN to "1"))
        AgentTranscriptStore(host.filesDir).save(id, listOf(
            UserMessage("a", "Orbit question"), AgentText("b", "Orbit secret reasoning", true),
            AgentText("c", "Orbit answer from history", false)))
        SyntheticConnections(targetContext).use { sandbox ->
            runBlocking(Dispatchers.Main.immediate) {
                val prefs = DesktopPrefs(sandbox)
                check(prefs.updateAssistantProvider("Codex") && prefs.selectAssistant("Codex", id))
                val drafts = if (rotate) host.assistantEditors.drafts.apply {
                    check(current.value.isEmpty())
                    current.value = "Typed marker"
                } else AssistantDrafts(mutableStateOf("Typed marker"))
                val windows = AssistantWindows(shell, this) { null }
                val closed = CompletableDeferred<Unit>()
                var state by mutableStateOf(ShellState(windows = listOf(thread), activeId = id))
                val origin = prefs.draftDestination(state)
                if (switches) {
                    val choice = drafts.review("Voice marker", origin, null) { true } as VoiceDecision.Choice
                    check(drafts.review("Voice marker", origin, choice) { true } == VoiceDecision.Opened)
                }
                val workspace = model.state.value
                fun attach(activity: MainActivity): ComposeView {
                    val panel = ComposeView(activity).apply { this.id = android.R.id.custom }
                    activity.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    panel.setContent {
                        OrionTheme {
                            SystemAssistantSheet(drafts.current, drafts, { prefs.draftDestination(state) },
                                { false }, drafts::switch, { _, _ -> false }, state, workspace, model, prefs,
                                {}, { _, _, _ -> error("Unexpected task") }, { false }, { _, _, _ -> false },
                                { _, _, _, _, _ -> false }, {}, {}, {}, {}, {}, windows, {}, { null }, { null }, { false },
                                { closed.complete(Unit) })
                        }
                    }
                    return panel
                }
                var panel = attach(host)
                if (switches) {
                    suspend fun openSearch(step: String) {
                        report.putString("stage", step)
                        findAssistantNode { it.text?.toString() == "Voice marker" }
                        val button = findAssistantNode { it.text?.toString() == "Find in chat" }
                        withContext(Dispatchers.IO) {
                            var target = button
                            while (!target.isClickable) target = checkNotNull(target.parent)
                            check(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        }
                        val input = findAssistantNode { it.isEditable && it.text.isNullOrEmpty() }
                        withContext(Dispatchers.IO) {
                            check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Orbit")
                            }))
                        }
                        findAssistantNode { it.text?.toString() == "Orbit answer from history" }
                    }
                    suspend fun assertReturned() {
                        findAssistantNode { it.text?.toString() == "Voice marker" }
                        check(drafts.voiceDraft && drafts.current.value == "Voice marker")
                        check(drafts.restorableText() == "Typed marker")
                    }
                    if (rotate) {
                        var activity = host
                        suspend fun selectAnswer() {
                            val answer = findAssistantNode { it.text?.toString() == "Orbit answer from history" }
                            withContext(Dispatchers.IO) {
                                var row = answer
                                while (!row.isClickable) row = checkNotNull(row.parent)
                                check(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                            }
                            findAssistantNode { it.text?.toString() == "Find again" }
                        }
                        suspend fun resize(orientation: Int) {
                            val monitor = addMonitor(MainActivity::class.java.name, null, false)
                            activity.requestedOrientation = orientation
                            val next = withContext(Dispatchers.IO) {
                                waitForMonitorWithTimeout(monitor, 45000) as? MainActivity
                            } ?: error("Missing new activity")
                            check(next !== activity && next.assistantEditors.drafts === drafts)
                            activity = next
                            panel = attach(next)
                            findAssistantNode { it.text?.toString() == "Find again" }
                            findAssistantNode { it.text?.toString() == "Orbit answer from history" }
                            check(drafts.searchReview?.query?.value == "Orbit")
                        }
                        openSearch("landscape")
                        selectAnswer()
                        resize(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                        report.putString("stage", "escape")
                        withContext(Dispatchers.IO) {
                            uiAutomation.executeShellCommand("input keyevent KEYCODE_ESCAPE").use { shellResult ->
                                android.os.ParcelFileDescriptor.AutoCloseInputStream(shellResult).readBytes()
                            }
                        }
                        withTimeout(5000) {
                            while (drafts.searchReview != null && !closed.isCompleted) delay(40)
                        }
                        check(!closed.isCompleted) { "Key dismissed the assistant instead of its search" }
                        assertReturned()
                        check(drafts.searchReview == null)
                        openSearch("portrait")
                        report.putString("stage", "select landscape match")
                        selectAnswer()
                        report.putString("stage", "rotate to portrait")
                        resize(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                        report.putString("stage", "back")
                        withContext(Dispatchers.IO) { sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }
                        withTimeout(5000) {
                            while (drafts.searchReview != null && !closed.isCompleted) delay(40)
                        }
                        check(!closed.isCompleted) { "Key dismissed the assistant instead of its search" }
                        assertReturned()
                        check(drafts.searchReview == null)
                    } else {
                        openSearch("project")
                        state = state.copy(windows = listOf(thread.copy(projectId = "orbit-new")))
                        assertReturned()
                        state = state.copy(windows = listOf(thread))
                        openSearch("provider")
                        state = state.copy(windows = listOf(thread.copy(ui = thread.ui + ("provider" to "Claude"))))
                        assertReturned()
                        val config = CustomAgentConfig("http://127.0.0.1:1/v1", "Alpha")
                        prefs.unlockAgent()
                        check(prefs.saveCustomAgent(config, 0))
                        val key = customSessionKey(id, config.endpoint, config.model, null)
                        withContext(Dispatchers.IO) {
                            AgentTranscriptStore(host.filesDir).save(key, listOf(
                                UserMessage("a", "Orbit question"), AgentText("c", "Orbit answer from history", false)))
                        }
                        state = state.copy(windows = listOf(thread.copy(ui = thread.ui + ("provider" to "Orion"))))
                        check(prefs.updateAssistantProvider("Orion") && prefs.selectAssistant("Orion", id))
                        openSearch("endpoint")
                        check(prefs.saveCustomAgent(config.copy(endpoint = "http://127.0.0.1:2/v1"), prefs.connectionRevision))
                        assertReturned()
                    }
                    drafts.switch()
                    check(drafts.hasOther)
                    closed.complete(Unit)
                }
                withTimeout(180_000) { closed.await() }
                check(drafts.current.value == "Typed marker")
                check(shell.state.value.windows == before.windows && shell.state.value.jobs == before.jobs)
                check(model.chat(id) == null)
                panel.disposeComposition()
                report.putString("step", "Typed marker preserved, no agent or jobs")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

private suspend fun Instrumentation.findAssistantNode(
    predicate: (AccessibilityNodeInfo) -> Boolean,
): AccessibilityNodeInfo = withContext(Dispatchers.IO) {
    fun locate(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            locate(child)?.let { return it }
        }
        return null
    }
    repeat(90) {
        delay(160)
        val root = uiAutomation.rootInActiveWindow ?: return@repeat
        if (root.packageName == targetContext.packageName) locate(root)?.let { return@withContext it }
    }
    error("Assistant control did not appear")
}
