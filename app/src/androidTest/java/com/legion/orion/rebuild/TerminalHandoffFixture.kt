package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Real Android PTY, isolated job state. No provider process or shell-store writes. */
internal fun Instrumentation.runTerminalHandoffFixture() {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.any { it.title.contains("Orbit") })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val window = ShellWindow("test", WindowType.Agent, "orbit", "Codex",
            ui = mapOf("provider" to "Codex", "view" to "terminal"))
        val job = ShellJob("first", window.id, "orbit", JobKind.Agent, "Test", "", OrionJobState.Running,
            1L, 1L, mapOf(AGENT_TERMINAL to "true", "provider" to "Codex"))
        val attachments = AgentAttachments()
        val chatWindow = window.copy(ui = window.ui + ("view" to "chat"))
        val selection = attachments.forChat(chatWindow, Agent.Codex, targetContext.cacheDir)
        selection.value = listOf("Orbit/notes.txt")
        val initial = ShellState(windows = listOf(window), jobs = listOf(job))
        val states = MutableStateFlow(initial)
        val waits = TerminalHandoffs(states)
        val release = CompletableDeferred<Unit>()
        runBlocking {
            withTimeout(150_000) {
                val ready = CompletableDeferred<TerminalSession>()
                val child = async {
                    terminalJob({
                        TerminalSession(listOf("/system/bin/sh", "-c", "read line && exit 0"), emptyMap(), targetContext.cacheDir)
                    }) { ready.complete(it) }
                }
                val pty = ready.await()
                try {
                    withContext(Dispatchers.Main) {
                        var allowExit by mutableStateOf(false)
                        activity.addContentView(ComposeView(activity).apply {
                            setContent {
                                OrionTheme {
                                    Surface {
                                        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                                            if (waits.pending(window.id)) TerminalWaitBar({}) { waits.cancel(window.id) }
                                            if (allowExit) PillButton("Exit test CLI", { release.complete(Unit) })
                                        }
                                    }
                                }
                            }
                        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                        check(waits.await(window, Agent.Codex, job) == HandoffResult.Cancelled)
                        check(!waits.pending(window.id) && pty.isRunning)
                        report.putString("cancel", "PTY still running")
                        val replaced = async(start = CoroutineStart.UNDISPATCHED) {
                            waits.await(window, Agent.Codex, job)
                        }
                        states.value = initial.copy(jobs = listOf(job.copy(id = "second"), job))
                        check(replaced.await() == HandoffResult.Changed)
                        check(!waits.pending(window.id) && pty.isRunning)
                        report.putString("replacement", "stale wait dropped")
                        states.value = initial
                        val normal = async(start = CoroutineStart.UNDISPATCHED) {
                            waits.await(window, Agent.Codex, job)
                        }
                        allowExit = true
                        release.await()
                        check(pty.isRunning && !normal.isCompleted)
                        pty.send("done\r")
                        check(child.await() == 0)
                        states.value = initial.copy(jobs = listOf(job.copy(state = OrionJobState.Finished)))
                        check(normal.await() == HandoffResult.Ready && !waits.pending(window.id))
                        check(attachments.forChat(window, Agent.Codex, targetContext.cacheDir) === selection)
                        check(attachments.forChat(chatWindow, Agent.Codex, targetContext.cacheDir).value ==
                            listOf("Orbit/notes.txt"))
                        report.putString("attachments", "Selection survived cancelled, replaced and finished PTY waits")
                        report.putString("exit", "ready after code 0")
                    }
                } finally { child.cancelAndJoin() }
            }
        }
        check(store.state.value.jobs == before.jobs)
        check(store.state.value.windows.map { it.id }.toSet() == before.windows.map { it.id }.toSet())
        result = Activity.RESULT_OK
    } catch (e: Exception) {
        report.putString("failure", e.toString())
    }
    finish(result, report)
}
