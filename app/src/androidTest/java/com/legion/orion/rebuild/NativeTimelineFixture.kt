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
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

/** Exercise the native chat surface without connecting an agent or saving a transcript. */
internal fun Instrumentation.runNativeTimelineFixture(large: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val before = shell.state.value
        check(before.jobs.none { it.active } && before.windows.any { "Orbit" in it.title })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val model = runBlocking { WorkspaceViewModel.load(host.application) }
        val window = shell.windows.open(WindowType.Agent, null, "Orbit timeline", background = true,
            initialUi = mapOf("provider" to "Codex", "min" to "1"))
        check(model.chat(window.id) == null)
        val history = if (large) List(6000) { index ->
            AgentText("old$index", "History $index " + "sample ".repeat(50), false)
        } else emptyList()
        runBlocking(Dispatchers.Main.immediate) {
            withTimeout(240_000) {
                val panel = ComposeView(host)
                host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                val done = CompletableDeferred<Unit>()
                var lines by mutableIntStateOf(45)
                var compact by mutableStateOf(false)
                var queued by mutableStateOf(false)
                panel.setContent {
                    val snapshot by shell.state.collectAsState()
                    val owner = snapshot.windows.first { it.id == window.id }
                    val messages = listOf(
                        UserMessage("question", "First question"),
                        ToolItem("read", "Read file", "read", "completed"),
                        ToolItem("write", "Write file", "edit", "completed"),
                        AgentText("reply", "Nebula landmark", false),
                        UserMessage("next", "Next question"),
                        AgentText("stream", (1..lines).joinToString("\n\n") {
                            when (it) {
                                39 -> "## Faraway beacon"
                                49 -> "```kt\n" + "val sample = ".repeat(8) + "quasar\n```"
                                else -> "Line $it"
                            }
                        }, false),
                    )
                    val state = AgentChatState(Agent.Codex, items = history + messages, working = !queued,
                        unsent = if (queued) listOf(UserMessage("backup", "Orbit unsent")) else emptyList())
                    OrionTheme {
                        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                            Row {
                                PillButton("More", { lines += 20 })
                                PillButton("Size", { compact = !compact })
                                PillButton("End", { queued = true })
                                PillButton("Finish", { done.complete(Unit) })
                            }
                            Box(if (compact) Modifier.size(310.dp, 380.dp) else Modifier.fillMaxSize()) {
                                AgentChatContent(owner, Agent.Codex, model, emptyList(), null, state)
                            }
                        }
                    }
                }
                done.await()
                check(lines > 45 && queued && compact)
                check(shell.state.value.jobs == before.jobs && model.chat(window.id) == null)
                report.putString("follow", shell.state.value.windows.first { it.id == window.id }.ui["chatFollow"] ?: "default")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
