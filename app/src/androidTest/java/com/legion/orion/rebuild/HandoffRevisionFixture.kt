package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import com.legion.orion.rebuild.ui.theme.OrionSheet
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.AgentText
import com.legion.orion.rebuild.ui.AgentTranscriptStore
import com.legion.orion.rebuild.ui.ChatNotice
import com.legion.orion.rebuild.ui.UserMessage
import com.legion.orion.rebuild.ui.customSessionKey
import com.legion.orion.rebuild.ui.shell.ASSISTANT_ORIGIN
import com.legion.orion.rebuild.ui.shell.readHandoffHistory
import com.legion.orion.rebuild.ui.shell.HandoffContent
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.draftEndpoint
import com.legion.orion.rebuild.ui.shell.HandoffRequest
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.ui.theme.PillButton
import kotlinx.coroutines.*

/** Exercise the actual handoff panel with isolated storage and no agent launch or provider. */
internal fun Instrumentation.runHandoffRevisionFixture(customSource: Boolean = false, long: Boolean = false) {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    val sandbox = SyntheticConnections(targetContext)
    var fixtureHome: java.io.File? = null
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val initial = shell.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val prefs = DesktopPrefs(sandbox)
        val project = Project("orbit", "Orbit", targetContext.cacheDir)
        val providerName = if (customSource) "Orion" else "Codex"
        val source = ShellWindow("chat", WindowType.Agent, project.id, "Orbit",
            ui = mapOf("provider" to providerName, ASSISTANT_ORIGIN to "1", "customProject" to project.id))
        val fixtureShell = com.legion.orion.rebuild.shell.ShellState(windows = listOf(source))
        val config = CustomAgentConfig("http://127.0.0.1:1/v1", "Alpha")
        val history = if (customSource) {
            val home = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "exchange-").toFile()
            fixtureHome = home
            AgentTranscriptStore(home).also { store ->
                fun key(projectId: String?) = customSessionKey(source.id, config.endpoint, config.model, projectId)
                store.save(key(null), listOf(UserMessage("1", "Wrong workspace"), AgentText("2", "Wrong reply", false)))
                store.save(key(project.id), listOf(UserMessage("1", "Check Orbit"),
                    AgentText("2", "Hidden thought", true), ChatNotice("3", "Tool details", false),
                    AgentText("4", if (long) "Orbit report ".repeat(950) + "End of answer" else "Orbit passed", false), UserMessage("5", "Interrupted request")))
            }
        } else null
        val done = CompletableDeferred<Unit>()
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withContext(Dispatchers.Main) {
                prefs.unlockAgent()
                check(prefs.saveCustomAgent(config, 0))
                fun review() = HandoffRequest(source, requireNotNull(prefs.draftEndpoint("Orion")))
                activity.addContentView(ComposeView(activity).apply {
                    setContent {
                        val scope = rememberCoroutineScope()
                        var request by remember { mutableStateOf(review()) }
                        var replaced by remember { mutableStateOf(false) }
                        OrionTheme {
                            OrionSheet("Handoff", { done.cancel() }, showTitle = false) {
                                val bounds = if (long) Modifier.size(320.dp, 460.dp) else Modifier.fillMaxWidth()
                                Column(bounds) {
                                    if (!customSource && !replaced) PillButton("Replace connection", {
                                        replaced = true
                                        scope.launch { prefs.saveCustomAgent(config, 1) }
                                    })
                                    HandoffContent(request, providerName, project, prefs, "Orion (Alpha)",
                                        saved = if (customSource) null else "Keep Orbit edits", readExchange = {
                                            if (history == null) emptyList() else readHandoffHistory(
                                                currentKey = { request.historyKey(fixtureShell, listOf(project), project,
                                                    prefs.draftEndpoint("Orion")) },
                                                busy = { false },
                                            ) { key -> withContext(Dispatchers.IO) { history.read(key) } }
                                        },
                                        cancel = { done.cancel() }, renew = { request = request.renew(requireNotNull(prefs.draftEndpoint("Orion"))) },
                                        stage = { provider, text, included ->
                                            val valid = if (long) {
                                                provider == "Codex" && text == "Check Orbit"
                                            } else if (customSource) {
                                                provider == "Codex" && text == "Request\nCheck Orbit\n\nLast reply\nOrbit passed"
                                            } else provider == "Orion" && text == "Keep Orbit edits" && request.reviewed.revision == 2L
                                            if (valid && included == null && request.current(provider, prefs.draftEndpoint("Orion"))) {
                                                done.complete(Unit)
                                            } else done.completeExceptionally(IllegalStateException("Unsafe handoff"))
                                        })
                                }
                            }
                        }
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            withTimeout(150_000) { done.await() }
        }
        check(shell.state.value.jobs == initial.jobs && shell.state.value.windows == initial.windows)
        report.putString("handoff", if (long) "exact question selected, no extra text or jobs"
            else if (customSource) "only completed Orbit exchange, no jobs or windows"
            else "fresh destination, text preserved, workspace reset, no jobs or windows")
        result = Activity.RESULT_OK
    } catch (error: Exception) {
        report.putString("failure", error.toString())
    } finally {
        sandbox.close()
        fixtureHome?.deleteRecursively()
    }
    finish(result, report)
}
