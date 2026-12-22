package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.draftDestination
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** Disposable Orbit clone only. All handles are counters, never real processes. */
internal fun Instrumentation.runStopBatchFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val window = initial.windows.first { "Orbit" in it.title && it.type == WindowType.Preview }
        val signal = targetContext.cacheDir.resolve("orbit-stop-replace")
        check(!signal.exists())
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val drafts = activity.assistantEditors.drafts
        val stopped = AtomicInteger()
        val expired = AtomicInteger()
        val ids = mutableListOf<String>()
        fun start(counter: AtomicInteger, fail: Boolean = false): String {
            val id = store.jobs.start(window.id, JobKind.Task, "Orbit mock") {
                counter.incrementAndGet()
                if (fail) error("Synthetic stop failure")
            }
            ids += id
            return id
        }
        fun awaitStep(label: String, ready: () -> Boolean) = runBlocking {
            report.putString("step", label)
            withTimeout(120_000) {
                while (!withContext(Dispatchers.Main) { ready() }) delay(100)
            }
        }
        try {
            awaitStep("preview") { activity.askOrionShortcut != null }
            runOnMainSync {
                val failed = start(expired, fail = true)
                val ok = start(expired)
                val batch = store.state.value.reviewJobStops()
                check(store.jobs.stopBatch(batch) == 1 && expired.get() == 2)
                check(store.jobs.stopBatch(batch) == null)
                check(!store.state.value.jobs.single { it.id == failed }.stopRequested)
                store.jobs.finish(failed, 0)
                store.jobs.finish(ok, 0)
                start(stopped)
                start(expired)
                val prefs = com.legion.orion.rebuild.ui.shell.DesktopPrefs(activity)
                drafts.edit(drafts.current, "stop all jobs", prefs.draftDestination(store.state.value))
                check(activity.askOrionShortcut?.invoke() == true)
            }
            awaitStep("Run, Cancel, Run, signal") { signal.exists() }
            runOnMainSync {
                check(expired.get() == 2 && stopped.get() == 0 && drafts.current.value == "stop all jobs")
                val before = store.state.value.reviewJobStops()
                store.jobs.finish(ids.last(), 0)
                start(stopped)
                check(store.jobs.stopBatch(before) == null && stopped.get() == 0)
            }
            awaitStep("Cancel, Run, Stop 2 jobs") { stopped.get() == 2 && drafts.current.value.isEmpty() }
            check(expired.get() == 2 && store.state.value.jobs.filter { it.active }.let { jobs ->
                jobs.size == 2 && jobs.all { it.id in ids && it.stopRequested }
            })
            report.putString("step", "Partial failure recovered. Replacement invalidated review. Two current handles called once.")
        } finally {
            runOnMainSync { ids.forEach { store.jobs.finish(it, 0) } }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
