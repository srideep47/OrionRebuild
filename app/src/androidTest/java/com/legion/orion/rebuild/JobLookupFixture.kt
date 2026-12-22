package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*

internal fun Instrumentation.runJobLookupFixture(narrow: Boolean, mode: String = "interrupted", dynamic: Boolean = false, readout: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.pendingInterruptions().isEmpty())
        check(before.windows.any { "Orbit" in it.title } && before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main.immediate) {
            withTimeout(180_000) {
                if (narrow) {
                    val done = CompletableDeferred<Unit>()
                    val panel = ComposeView(host)
                    host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    val jobs = (1..24).map { n ->
                        ShellJob("j$n", "w$n", "orbit", if (n % 2 == 0) JobKind.Server else JobKind.Terminal,
                            "Orbit job $n", "Synthetic interruption", OrionJobState.Interrupted, 1, System.currentTimeMillis() + n)
                    }
                    val state = androidx.compose.runtime.mutableStateOf(ShellState(jobs = jobs + listOf(
                        jobs.first().copy(id = "old", title = "Dismissed", seen = true),
                        jobs.first().copy(id = "active", title = "Orbit build", state = OrionJobState.Running),
                        jobs.last().copy(id = "waiting", title = "Orbit review", state = OrionJobState.NeedsYou),
                        jobs.first().copy(id = "prior", title = "Orbit old", state = OrionJobState.Failed, seen = true),
                        jobs.last().copy(id = "failed", title = "Orbit new", state = OrionJobState.Failed))))
                    val owners = state.value.jobs.groupBy { it.windowId }.map { (id, rows) ->
                        ShellWindow(id, WindowType.Terminal, "orbit", id, rows.map { it.id })
                    }
                    state.value = state.value.copy(windows = owners)
                    val filter = WorkspaceJobFilter.entries.single { it.name.lowercase() == mode }
                    val spoken = mutableListOf<String>()
                    var releases = 0
                    val reader = if (readout) ResultSpeech(host.liveControls) {
                        object : ResultSpeaker {
                            override fun play(text: String, started: () -> Unit, finished: (String?) -> Unit) {
                                spoken += text
                                started()
                            }
                            override fun release() { releases++ }
                        }
                    } else null
                    panel.setContent {
                        OrionTheme {
                            Box(Modifier.fillMaxSize()) {
                                Column(Modifier.width(280.dp).height(300.dp).padding(8.dp)) {
                                    WorkspaceJobs(filter, state.value, listOf(Project("orbit", "Orbit", targetContext.cacheDir)),
                                        { done.complete(Unit) }, { page ->
                                            if ((mode == "running" && page == ActivityPage.Running) ||
                                                (mode == "failed" && page == ActivityPage.Attention)) done.complete(Unit)
                                            else done.completeExceptionally(IllegalStateException("Unexpected navigation"))
                                        }, reader = reader)
                                }
                            }
                        }
                    }
                    if (dynamic) {
                        val signal = targetContext.cacheDir.resolve(if (readout) "orbit-count-update" else "orbit-job-update")
                        while (!withContext(Dispatchers.IO) { signal.exists() }) delay(100)
                        state.value = state.value.copy(jobs = state.value.jobs.map {
                            if (it.id == "waiting") it.copy(state = OrionJobState.Finished) else it
                        })
                    }
                    done.await()
                    if (readout) {
                        val all = "Running jobs. 2 total. 1 running, 1 waiting for input."
                        val waiting = "Running jobs. 1 of 2 match. 0 running, 1 waiting for input."
                        val single = "Running jobs. 1 total. 1 running, 0 waiting for input."
                        check(spoken == listOf(all, waiting, "Running jobs. No matches out of 1.", single, single, single))
                        check(releases == spoken.size && reader?.active == false && !host.liveControls.busy())
                        report.putInt("released", releases)
                    }
                } else {
                    while (host.askOrionShortcut == null) delay(100)
                    val drafts = host.assistantEditors.drafts
                    check(drafts.current.value.isEmpty())
                    val dest = DesktopPrefs(host).draftDestination(before)
                    drafts.edit(drafts.current, "Show $mode jobs", dest)
                    check(host.askOrionShortcut?.invoke() == true)
                    report.putString("step", "Run typed lookup, Back, Clear text")
                    while (drafts.current.value.isNotEmpty()) delay(100)
                    val voice = "Orion, please open $mode jobs"
                    drafts.appendDictation(drafts.current, voice, dest)
                    check(drafts.temporary && drafts.restorableText().isEmpty())
                    report.putString("step", "Run spoken lookup, Show jobs, Back, append A")
                    while (drafts.current.value == voice) delay(100)
                    check(drafts.current.value == voice + "A" && drafts.restorableText().isEmpty())
                    report.putString("step", "Remove A and use Show jobs then Open Activity")
                    while (drafts.current.value != voice) delay(100)
                    val signal = targetContext.cacheDir.resolve("orbit-activity-observed-$mode")
                    while (!withContext(Dispatchers.IO) { signal.exists() }) delay(100)
                    check(drafts.current.value == voice && drafts.restorableText().isEmpty())
                }
                check(store.state.value.jobs == before.jobs && store.state.value.windows == before.windows)
            }
        }
        report.putString("step", if (narrow) "280 dp panel returned. No job or window changes."
            else "Typed and simulated speech stayed local. Voice remained temporary. No jobs or window changes.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
