package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.shell.DraftDestination
import kotlinx.coroutines.*

/** Real activity recreation and concurrent model loads on an idle emulator. */
internal fun Instrumentation.runStartupFixture(wide: Boolean) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val model = runBlocking {
            withTimeout(30_000) {
                val models = List(8) { async(Dispatchers.Default) { WorkspaceViewModel.load(activity.application) } }.awaitAll()
                models.first().also { first -> check(models.all { it === first }) }
            }
        }
        val projects = model.state.value.projects.map { it.id }
        check(projects.isNotEmpty() && model.state.value.selected?.id in projects)
        fun awaitDesktop(host: MainActivity, timeout: Long) = runBlocking {
            withTimeout(timeout) {
                while (!withContext(Dispatchers.Main) { host.askOrionShortcut != null }) delay(100)
            }
        }
        awaitDesktop(activity, 100_000)
        if (wide) {
            check(activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
            check(activity.desktopReadings.resources.value == null)
        }
        val monitor = addMonitor(MainActivity::class.java.name, null, false)
        try {
            runOnMainSync {
                val drafts = activity.assistantEditors.drafts
                check(drafts.current.value.isEmpty())
                drafts.edit(drafts.current, "Orbit launch check", DraftDestination("Codex", null, "", ""))
                if (wide) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else activity.recreate()
            }
            val next = waitForMonitorWithTimeout(monitor, 30_000) as? MainActivity ?: error("Missing recreated activity")
            check(next !== activity)
            awaitDesktop(next, 20_000)
            runOnMainSync {
                val drafts = next.assistantEditors.drafts
                check(drafts.current.value == "Orbit launch check")
                drafts.edit(drafts.current, "", DraftDestination("Codex", null, "", ""))
            }
            if (wide) {
                check(next.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                val readings = next.desktopReadings.resources
                // Inspect the value without subscribing. Only the visible rail should start sampling.
                runBlocking {
                    withTimeout(10_000) {
                        while (readings.value == null) delay(100)
                        check(requireNotNull(readings.value).cores > 0)
                    }
                }
                report.putString("rail", "Visible at width " + next.resources.configuration.screenWidthDp + "dp")
                // waitForMonitorWithTimeout unregisters the monitor after each match.
                addMonitor(monitor)
                runOnMainSync { next.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                val portrait = waitForMonitorWithTimeout(monitor, 30_000) as? MainActivity ?: error("Portrait did not return")
                awaitDesktop(portrait, 20_000)
                check(portrait.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
                runBlocking {
                    withTimeout(10_000) { while (readings.value != null) delay(100) }
                }
                check(portrait.desktopReadings.resources === readings)
                runOnMainSync { portrait.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
            check(runBlocking { WorkspaceViewModel.load(next.application) } === model)
            check(projects == model.state.value.projects.map { it.id })
            check(store.state.value.jobs == initial.jobs && store.state.value.windows == initial.windows)
        } finally {
            removeMonitor(monitor)
        }
    }
    report.putString("startup", result.exceptionOrNull()?.stackTraceToString()?.take(600)
        ?: "Eight loads shared one model. Desktop, draft and projects survived recreation. No job or window changes.")
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
