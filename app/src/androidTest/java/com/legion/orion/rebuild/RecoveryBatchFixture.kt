package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.ActivitySheet
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.AgentChatState
import com.legion.orion.rebuild.ui.AgentRecovery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.*

/** Late arrival between composition and tap. No work enters the actual job registry. */
internal fun Instrumentation.runRecoveryBatchFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val projects = listOf(Project("orbit", "Orbit", targetContext.cacheDir))
        val job = ShellJob("one", "window", "orbit", JobKind.Terminal, "Orbit shell", "Synthetic",
            OrionJobState.Interrupted, 1, 2, mapOf("shell" to "ubuntu"))
        val owner = ShellWindow("window", WindowType.Terminal, "orbit", "Orbit", listOf(job.id))
        var displayed by mutableStateOf(ShellState(listOf(owner), listOf(job), recoveryPending = true))
        val done = CompletableDeferred<Unit>()
        var presses = 0
        var restartChecked = false
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                val frame = displayed
                OrionTheme {
                    ActivitySheet(frame, projects, 0, {}, { null }, {}, { _, _ -> false }, {}, { tapped ->
                        val changed = frame.copy(windows = listOf(owner.copy(projectId = "replaced")))
                        restartChecked = tapped == job &&
                            RestartReview.capture(tapped, frame, projects).resolve(changed, projects) == null
                    }, {
                        runCatching {
                            if (frame != displayed) return@runCatching
                            check(restartChecked)
                            presses++
                            val live = if (presses == 1) frame.copy(jobs = frame.jobs +
                                job.copy(id = "late", title = "Orbit late")) else frame
                            val next = live.dismissInterrupted(frame.jobs)
                            check(next.jobs.first().seen)
                            check(next.recoveryPending == (presses == 1))
                            check(next.jobs.last().seen == (presses == 2))
                            displayed = next
                            if (presses == 2) done.complete(Unit)
                        }.onFailure { done.completeExceptionally(it) }
                    })
                }
            }
        }
        runBlocking { withTimeout(120_000) { done.await() } }
        val synthetic = ShellState(listOf(owner), listOf(job))
        val review = RestartReview.capture(job, synthetic, projects)
        var calls = 0
        var current = synthetic
        repeat(2) {
            review.resolve(current, projects)?.let {
                calls++
                current = current.dismissInterrupted(listOf(job))
            }
        }
        check(calls == 1)
        report.putString("step", "Late interrupt survived the first dismissal. Two simulated restart taps admitted once.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Use the real Main dispatcher and synthetic state flows only. */
internal fun Instrumentation.runAgentRecoveryFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        runBlocking(Dispatchers.Main.immediate) {
            withTimeout(5000) {
                val gate = AgentRecovery(this, 200)
                for (agent in Agent.entries) {
                    val start = AgentChatState(agent)
                    val signal = MutableStateFlow(start)
                    val late = MutableStateFlow(start)
                    var count = 0
                    gate.observe("orbit", late, { true }) { error("Canceled") }
                    gate.cancel("orbit")
                    gate.observe("orbit", signal, { true }) { error("Timed out") }
                    late.value = start.copy(connected = true)
                    while (gate.pending("orbit")) delay(10)
                    gate.observe("orbit", signal, { true }) { error("Ended") }
                    signal.value = start.copy(ended = true)
                    while (gate.pending("orbit")) delay(10)
                    signal.value = start
                    repeat(100) { gate.observe("orbit", signal, { true }) { count++ } }
                    check(count == 0)
                    signal.value = start.copy(connected = true)
                    while (gate.pending("orbit")) delay(10)
                    check(count == 1)
                    report.putString(agent.name, "Cancel, timeout, end and retry passed. 100 taps, one acknowledgment.")
                }
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Fake startup callbacks and synthetic child IDs. No PTY, launcher or web connection. */
internal fun Instrumentation.runSessionRecoveryFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val projects = listOf(Project("orbit", "Orbit", targetContext.cacheDir))
        val main = ShellJob("primary", "w", "orbit", JobKind.Terminal, "Orbit", "",
            OrionJobState.Interrupted, 1, 2, mapOf("shell" to "ubuntu"))
        val extra = main.copy(id = "extra", details = main.details + ("terminalTab" to "old"))
        val window = ShellWindow("w", WindowType.Terminal, "orbit", "Orbit", listOf(main.id, extra.id))
        var shell = ShellState(listOf(window), listOf(main, extra), recoveryPending = true)
        fun register(original: ShellJob): Pair<RestartReview, String> {
            val review = RestartReview.capture(original, shell, projects)
            check(review.resolve(shell, projects) != null)
            val child = original.copy(id = "child-" + shell.jobs.size, state = OrionJobState.Running,
                details = original.details + (RESTART_OF to original.id))
            shell = shell.copy(jobs = listOf(child) + shell.jobs,
                windows = shell.windows.map { it.copy(jobIds = it.jobIds + child.id) })
            repeat(100) { check(RestartReview.capture(original, shell, projects).resolve(shell, projects) == null) }
            return review to child.id
        }
        runBlocking(Dispatchers.Main.immediate) {
            val (tab, tabId) = register(extra)
            val (failed, failedId) = register(main)
            shell = shell.copy(jobs = shell.jobs.map { if (it.id == failedId) it.copy(state = OrionJobState.Failed) else it })
            val (retry, retryId) = register(main)
            check(!failed.sessionReady(shell, projects, failedId))
            check(!retry.sessionReady(shell, projects, tabId))
            check(tab.sessionReady(shell, projects, tabId))
            shell = shell.dismissInterrupted(listOf(extra))
            check(shell.recoveryPending && retry.sessionReady(shell, projects, retryId))
            shell = shell.dismissInterrupted(listOf(main))
            check(!shell.recoveryPending && !retry.sessionReady(shell, projects, retryId))
            var polls = 0
            check(com.legion.orion.rebuild.ui.awaitDisplaySocket({ true }, { ++polls == 3 }, 1000, 10))
            check(!com.legion.orion.rebuild.ui.awaitDisplaySocket({ true }, { false }, 100, 10))
            var links = 0
            val reader = com.legion.orion.rebuild.runtime.LinuxAppUrlReader { links++ }
            reader.accept("waiting\nhttp://example.invalid:8080/\n".toByteArray())
            check(links == 0)
            reader.accept("http://127.0.0.1:8181/\nhttp://localhost:8182/\n".toByteArray())
            check(links == 1)
        }
        report.putString("step", "300 duplicate starts blocked. Tab, failed primary retry, stale callbacks, display and preview passed.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
