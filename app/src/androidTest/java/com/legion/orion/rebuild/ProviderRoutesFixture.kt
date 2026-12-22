package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.ActivitySheet
import com.legion.orion.rebuild.ui.shell.AssistantTimeline
import com.legion.orion.rebuild.ui.shell.TaskRoute
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*

/** In-memory provider review. No chat client, tools, approval handlers or job registration. */
internal fun Instrumentation.runProviderRoutesFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val owner = ShellWindow("chat", WindowType.Agent, "orbit", "Orbit review", jobIds = listOf("turn"),
            ui = mapOf("provider" to "Codex", "view" to "chat", "min" to "1", "jobId" to "old"))
        val other = owner.copy(id = "other", jobIds = emptyList())
        val job = ShellJob("turn", owner.id, "orbit", JobKind.Agent, "Codex", "Check this request",
            OrionJobState.NeedsYou, 1, 1, mapOf("provider" to "Codex"),
            input = JobInput.AgentReview, requestId = "fixture", reviewGeneration = 2)
        val shell = ShellState(windows = listOf(other, owner), jobs = listOf(job))
        val projects = listOf(Project("orbit", "Orbit", targetContext.cacheDir))
        val done = CompletableDeferred<Unit>()
        runOnMainSync {
            val panel = ComposeView(activity)
            activity.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    var step by remember { mutableIntStateOf(0) }
                    var stale by remember(step) { mutableStateOf(true) }
                    val visible = if (stale) shell.copy(jobs = listOf(job.copy(reviewGeneration = 1))) else shell
                    val choose: (ShellJob) -> ReviewFailure? = { expected ->
                        val route = shell.reviewNavigation(expected)
                        if (stale) {
                            check(route.failure == ReviewFailure.Changed && route.state === shell)
                            stale = false
                        } else {
                            check(route.failure == null && route.state.activeId == owner.id)
                            check(route.state.activeWindow?.ui == owner.ui - "jobId" - "min")
                            check(route.state.jobs == shell.jobs)
                            if (step == 3) done.complete(Unit) else step++
                        }
                        route.failure
                    }
                    val compact = step >= 2
                    val config = Configuration(LocalConfiguration.current)
                    if (compact) config.screenHeightDp = 360
                    CompositionLocalProvider(LocalConfiguration provides config) {
                        key(step) {
                            if (step % 2 == 0) ActivitySheet(visible, projects, 0, {}, choose, {},
                                { _, _ -> error("Inline response") }, {}, {})
                            else Surface {
                                val size = if (compact) Modifier.fillMaxWidth().height(360.dp) else Modifier.fillMaxSize()
                                Column(size.safeDrawingPadding()) {
                                    AssistantTimeline(visible, projects, {}, choose, TaskRoute.Pending, initialQuery = "Orbit") {
                                        error("Expected review navigation")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        runBlocking { withTimeout(180_000) { done.await() } }
        report.putString("step", "Activity and pending tasks, full and compact. Four stale taps blocked, four exact owners, no decisions.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
