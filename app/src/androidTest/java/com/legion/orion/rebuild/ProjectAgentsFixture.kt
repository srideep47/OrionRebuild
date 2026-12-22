package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import kotlinx.coroutines.*

/** Unavailable runtime only. Switching existing windows and creating an offline chat must not start jobs. */
internal fun Instrumentation.runProjectAgentsFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val projects = initial.windows.filter { it.title.contains("Orbit") }.mapNotNull { it.projectId }.distinct()
        check(projects.size >= 2)
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withTimeout(300_000) {
                withContext(Dispatchers.Main) {
                    while (activity.askOrionShortcut == null) delay(125)
                    val model = com.legion.orion.rebuild.ui.WorkspaceViewModel.load(activity.application)
                    check(!model.state.value.ready && model.state.value.setupFailed)
                    val project = projects.first()
                    fun seed(pid: String, name: String, provider: String) =
                        store.windows.open(WindowType.Agent, pid, name, background = true,
                            initialUi = mapOf(ASK_ORION to "1", "provider" to provider, "view" to "chat", "min" to "1"))
                    seed(projects[1], "Other Orbit", "Codex")
                    seed(project, "Orbit alpha", "Codex")
                    val beta = seed(project, "Orbit beta", "Codex")
                    val source = seed(project, "Orbit source", "Claude")
                    store.windows.focus(source.id)
                    val count = initial.windows.size + 4
                    report.putString("step", "Choose Orbit beta")
                    while (store.state.value.activeId != beta.id) delay(125)
                    check(store.state.value.windows.size == count)
                    check(store.state.value.jobs == initial.jobs)
                    report.putString("step", "Open one new Codex chat")
                    while (store.state.value.windows.size == count) delay(125)
                    val next = store.state.value
                    check(next.windows.size == count + 1 && next.jobs == initial.jobs)
                    val opened = checkNotNull(next.activeWindow)
                    check(opened.projectId == project && opened.ui["provider"] == "Codex" &&
                        opened.id != beta.id && next.windows.any { it.id == source.id && it.open })
                    report.putString("step", "Exact project window focused. One new Codex chat. Existing sessions kept.")
                }
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Run after projectAgents on the same idle clone. Recreate while the nested setup panel is open. */
internal fun Instrumentation.runPickerRestoreFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val source = initial.windows.single { it.title == "Orbit source" }
        val beta = initial.windows.single { it.title == "Orbit beta" && it.projectId == source.projectId }
        val signal = targetContext.cacheDir.resolve("orbit-picker-recreate")
        check(!signal.exists())
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun awaitStep(name: String, ready: () -> Boolean) = runBlocking {
            report.putString("step", name)
            withTimeout(120_000) {
                while (!withContext(Dispatchers.Main) { ready() }) delay(100)
            }
        }
        awaitStep("preview") { activity.askOrionShortcut != null }
        runOnMainSync { store.windows.focus(source.id) }
        awaitStep("signal on Codex setup") { signal.exists() }
        val monitor = addMonitor(MainActivity::class.java.name, null, false)
        try {
            runOnMainSync { activity.recreate() }
            val host = waitForMonitorWithTimeout(monitor, 30_000) as? MainActivity ?: error("No replacement")
            awaitStep("desktop restored") { host.askOrionShortcut != null }
        } finally {
            removeMonitor(monitor)
        }
        awaitStep("Choose Orbit beta after recreation") { store.state.value.activeId == beta.id }
        val final = store.state.value
        check(final.jobs == initial.jobs && final.windows.map { it.id }.toSet() == initial.windows.map { it.id }.toSet())
        report.putString("step", "Recreated activity and focused the exact existing window without new jobs or sessions.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
