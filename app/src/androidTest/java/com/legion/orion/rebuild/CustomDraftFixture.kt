package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.AgentDrafts
import com.legion.orion.rebuild.ui.DraftFiles
import com.legion.orion.rebuild.ui.SavedDraftButton
import com.legion.orion.rebuild.ui.customSessionKey
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Uses a private, temporary draft directory. Never configures a model or touches real drafts. */
internal fun Instrumentation.runCustomDraftFixture() {
    val report = Bundle()
    var status = Activity.RESULT_CANCELED
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val temporary = File(targetContext.cacheDir, "qa-drafts-" + UUID.randomUUID())
    val files = DraftFiles(temporary)
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        check(initial.windows.any { it.title.contains("Orbit") })
        check(temporary.mkdir())
        val done = CountDownLatch(1)
        val chat = customSessionKey("qa", "offline", "Test model", null)
        val project = customSessionKey("qa", "offline", "Test model", "orbit-qa")
        files.write("qa", "Unassigned example")
        files.write("qa\u0000$chat", "Existing private draft")
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (true) {
            var ready = false
            runOnMainSync { ready = activity.reviewVoiceDraft != null }
            if (ready) break
            check(System.nanoTime() < deadline) { "Open Preview desktop UI first" }
            Thread.sleep(250)
        }
        // Match real Ask Orion routing to the editor identity, without configuring or sending anything.
        val model = kotlinx.coroutines.runBlocking { WorkspaceViewModel.load(activity.application) }
        val projectId = initial.windows.first { it.title.contains("Orbit") && it.projectId != null }.projectId
        val orbit = model.state.value.projects.single { it.id == projectId }
        val windowId = UUID.randomUUID().toString()
        val window = ShellWindow(windowId, WindowType.Agent, null, "Fixture", ui = mapOf("provider" to "Orion"))
        val config = CustomAgentConfig("https://offline.invalid", "Test model")
        var routesMatched = false
        runOnMainSync {
            val unassigned = model.agentDraft(windowId)
            val chatEditor = model.agentDraft(windowId, model.customSession(windowId, config.endpoint, config.model, null).key)
            val projectEditor = model.agentDraft(windowId, model.customSession(windowId, config.endpoint, config.model, orbit).key)
            val scoped = window.copy(ui = window.ui + ("customProject" to orbit.id))
            routesMatched = chatEditor !== projectEditor && chatEditor !== unassigned &&
                model.assistantDraft(window, config, null) === chatEditor &&
                model.assistantDraft(scoped, config, orbit) === projectEditor &&
                model.assistantDraft(window, CustomAgentConfig(), null) === unassigned
        }
        check(routesMatched) { "Ask Orion staged into the wrong editor" }
        report.putString("routes", "Chat only, Orbit and unconfigured destinations matched")
        runOnMainSync {
            val drafts = AgentDrafts(scope, files) { report.putString("storage", it) }
            val source = drafts.forWindow("qa")
            val occupied = drafts.forWindow("qa", chat)
            val empty = drafts.forWindow("qa", project)
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    var selected by remember { mutableStateOf(false) }
                    val editor = if (selected) empty else occupied
                    val contents: String by editor
                    val original: String by source
                    OrionTheme {
                        Surface {
                            Column(Modifier.fillMaxWidth().padding(40.dp)) {
                                Text(if (selected) "Orbit fixture" else "Chat only fixture")
                                Text(contents.ifEmpty { "Empty composer" })
                                SavedDraftButton(source, editor, "Test model",
                                    if (selected) "Orbit" else "Chat only", if (selected) "orbit-qa" else null, false)
                                TextButton({ selected = !selected }) { Text("Switch workspace") }
                                if (!selected && contents == "Existing private draft" && source.loaded && original.isEmpty()) {
                                    TextButton({ done.countDown() }) { Text("Verify transfer") }
                                }
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        check(done.await(180, TimeUnit.SECONDS))
        runBlocking { withTimeout(5000) { scope.coroutineContext.job.children.toList().joinAll() } }
        check(!report.containsKey("storage"))
        check(files.read("qa").isEmpty())
        check(files.read("qa\u0000$chat") == "Existing private draft")
        check(files.read("qa\u0000$project") == "Unassigned example")
        check(store.state.value.jobs == initial.jobs && store.state.value.windows == initial.windows)
        report.putString("verified", "Only Orbit received the saved draft. Chat-only draft retained.")
        status = Activity.RESULT_OK
    } catch (error: Throwable) {
        report.putString("failure", error.toString())
    } finally {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        files.prune(emptySet())
        File(temporary, "agent-drafts").delete()
        temporary.delete()
    }
    finish(status, report)
}
