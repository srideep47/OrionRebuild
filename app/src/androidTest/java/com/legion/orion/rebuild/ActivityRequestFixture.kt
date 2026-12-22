package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.draftDestination
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** Synthetic Activity prompts. No external agent, real shell or permission change. */
internal fun Instrumentation.runActivityRequestFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val window = initial.windows.first { "Orbit" in it.title && it.type == WindowType.Preview }
        val signal = targetContext.cacheDir.resolve("orbit-new-question")
        check(!signal.exists())
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val drafts = activity.assistantEditors.drafts
        fun awaitStep(name: String, ready: () -> Boolean) = runBlocking {
            report.putString("step", name)
            withTimeout(150_000) {
                while (!withContext(Dispatchers.Main) { ready() }) delay(100)
            }
        }
        awaitStep("preview") { activity.askOrionShortcut != null }
        val id = runBlocking { withContext(Dispatchers.Main) {
            store.jobs.start(window.id, JobKind.Task, "Orbit mock") {}
        } }
        val stale = AtomicInteger()
        val denials = AtomicInteger()
        val replies = AtomicInteger()
        val unexpected = AtomicInteger()
        try {
            lateinit var old: String
            runOnMainSync {
                val blank = checkNotNull(store.jobs.awaitInput(id, JobInput.Approval, " ") { stale.incrementAndGet(); true })
                check(!store.jobs.respond(id, "allow", blank))
                old = checkNotNull(store.jobs.awaitInput(id, JobInput.Approval, "Orbit first request") {
                    stale.incrementAndGet(); true
                })
                store.jobs.updateSummary(id, "Background progress")
                check(store.state.value.jobs.single { it.id == id }.summary == "Orbit first request")
                val target = DesktopPrefs(activity).draftDestination(store.state.value)
                drafts.edit(drafts.current, "activity", target)
                check(activity.askOrionShortcut?.invoke() == true)
            }
            awaitStep("Run activity and signal") { signal.exists() }
            lateinit var replacement: String
            runOnMainSync {
                replacement = checkNotNull(store.jobs.awaitInput(id, JobInput.Approval, "Orbit replacement request") {
                    if (it == "deny") denials.incrementAndGet() else unexpected.incrementAndGet()
                    true
                })
                check(!store.jobs.respond(id, "allow", old) && stale.get() == 0)
            }
            awaitStep("Deny replacement") { denials.get() == 1 }
            runOnMainSync {
                check(!store.jobs.respond(id, "deny", replacement))
                checkNotNull(store.jobs.awaitInput(id, JobInput.Reply, "Enter the Orbit test label") {
                    if (it != "Orbit135") unexpected.incrementAndGet()
                    replies.incrementAndGet() == 2
                })
            }
            awaitStep("Send Orbit135 twice") { replies.get() == 2 }
            check(unexpected.get() == 0 && stale.get() == 0 && denials.get() == 1)
            check(store.state.value.jobs.single { it.id == id }.requestId == null)
            report.putString("step", "Progress ignored, blank and stale grants blocked, one denial, retry accepted.")
        } finally {
            runOnMainSync { store.jobs.finish(id, 0) }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
