package com.legion.orion.rebuild

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionSheet
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*

/** Overlay the real review on two activity instances, without opening an agent or submitting a draft. */
internal fun Instrumentation.runHandoffRecreateFixture() {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    val sandbox = SyntheticConnections(targetContext)
    val marker = "OrbitReview99"
    val saved = CompletableDeferred<Boolean>()
    val rotate = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()
    try {
        check(Build.VERSION.SDK_INT >= 29 && Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val initial = shell.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val prefs = DesktopPrefs(sandbox)
        val project = Project("orbit", "Orbit", targetContext.cacheDir)
        val source = ShellWindow("chat", WindowType.Agent, project.id, "Orbit", ui = mapOf("provider" to "Codex"))
        val first = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity

        fun present(activity: MainActivity, restored: Boolean) {
            val drafts = activity.assistantEditors.drafts
            val request = requireNotNull(drafts.handoff)
            activity.addContentView(ComposeView(activity).apply {
                id = android.view.View.generateViewId()
                setContent {
                    OrionTheme {
                        OrionSheet("Handoff", { cancelled.cancel() }, showTitle = false) {
                            Column(Modifier.fillMaxWidth()) {
                                if (!restored) PillButton("Recreate activity", { rotate.complete(Unit) })
                                HandoffContent(request, "Codex", project, prefs, "Orion (Alpha)",
                                    saved = marker, readExchange = { emptyList() },
                                    cancel = {
                                        drafts.endHandoff(request)
                                        if (restored && drafts.handoff == null && request.editor.value.isEmpty()) {
                                            cancelled.complete(Unit)
                                        } else cancelled.cancel()
                                    }, renew = { cancelled.cancel() },
                                    stage = { _, _, _ -> cancelled.cancel(); false })
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        val monitor = addMonitor(MainActivity::class.java.name, null, false)
        try {
            runBlocking {
                withContext(Dispatchers.Main) {
                    prefs.unlockAgent()
                    check(prefs.saveCustomAgent(CustomAgentConfig("http://127.0.0.1:1/v1", "Alpha"), 0))
                    val drafts = first.assistantEditors.drafts
                    check(drafts.handoff == null)
                    drafts.beginHandoff(source, requireNotNull(prefs.draftEndpoint("Orion")))
                    first.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                        override fun onActivityPostSaveInstanceState(activity: Activity, outState: Bundle) {
                            val parcel = Parcel.obtain()
                            try {
                                parcel.writeBundle(outState)
                                val bytes = parcel.marshall()
                                saved.complete(listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)
                                    .none { bytes.toString(it).contains(marker) })
                            } catch (error: Exception) {
                                saved.completeExceptionally(error)
                            } finally { parcel.recycle() }
                        }
                        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
                        override fun onActivityStarted(activity: Activity) {}
                        override fun onActivityResumed(activity: Activity) {}
                        override fun onActivityPaused(activity: Activity) {}
                        override fun onActivityStopped(activity: Activity) {}
                        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
                        override fun onActivityDestroyed(activity: Activity) {}
                    })
                    present(first, false)
                }
                withTimeout(150_000) { rotate.await() }
                withContext(Dispatchers.Main) {
                    check(first.assistantEditors.drafts.handoff?.editor?.value == marker + "Z")
                    first.recreate()
                }
                val next = waitForMonitorWithTimeout(monitor, 20_000) as? MainActivity
                    ?: error("Missing recreated activity")
                check(withTimeout(10_000) { saved.await() }) { "Marker appeared in saved state" }
                withContext(Dispatchers.Main) {
                    check(next !== first && next.assistantEditors.drafts.handoff?.editor?.value == marker + "Z")
                    present(next, true)
                }
                withTimeout(90_000) { cancelled.await() }
            }
        } finally { removeMonitor(monitor) }
        check(shell.state.value.jobs == initial.jobs && shell.state.value.windows == initial.windows)
        report.putString("recreated", "edits retained in memory, no marker in saved state, cancel cleared review")
        result = Activity.RESULT_OK
    } catch (error: Exception) {
        report.putString("failure", error.toString() + " at " + error.stackTrace.firstOrNull())
    } finally { sandbox.close() }
    finish(result, report)
}
