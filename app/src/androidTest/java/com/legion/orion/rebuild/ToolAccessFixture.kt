package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*
import java.nio.file.Files

/** Toggle simulated runtime state without creating an executable tool or HTTP connection. */
internal fun Instrumentation.runToolAccessFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val before = shell.state.value
        check(before.jobs.none { it.active } && before.windows.any { "Orbit" in it.title })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val home = Files.createTempDirectory(targetContext.cacheDir.toPath(), "qa-tools-").toFile()
        val project = Project("orbit", "Orbit", home)
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val drafts = AgentDrafts(scope, DraftFiles(home)) { error(it) }
        val session = CustomModelSession("orbit", AgentTranscriptStore(home), null)
        val sent = mutableListOf<Boolean>()
        try {
            runBlocking(Dispatchers.Main.immediate) {
                withTimeout(180_000) {
                    var ready by mutableStateOf(false)
                    var compact by mutableStateOf(false)
                    val done = CompletableDeferred<Unit>()
                    val panel = ComposeView(host)
                    host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    panel.setContent {
                        OrionTheme {
                            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                                Row {
                                    PillButton(if (ready) "Offline" else "Ready", { ready = !ready })
                                    PillButton("Resize", { compact = !compact })
                                    PillButton("Finish", { done.complete(Unit) })
                                }
                                Box(if (compact) Modifier.size(300.dp, 240.dp) else Modifier.fillMaxSize()) {
                                    CustomModelWindow("fixture", CustomAgentConfig("https://offline.invalid", "Alpha"),
                                        WorkspaceUiState(projects = listOf(project), ready = ready), true, project.id,
                                        {}, {}, {}, { check(it == project); session }, { drafts.forWindow("fixture", it) },
                                        { emptyList() }, { client, text, tools ->
                                            check(client === session && text == "Orbit")
                                            sent += tools
                                        }, { _, _ -> error("Unexpected stop") })
                                }
                            }
                        }
                    }
                    done.await()
                    check(sent == listOf(false, true, false)) { sent.toString() }
                    check(shell.state.value.jobs == before.jobs && shell.state.value.windows == before.windows)
                }
            }
            report.putString("step", "One session, same draft. Send flags off, on, off. No HTTP or execution.")
        } finally {
            scope.cancel()
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
