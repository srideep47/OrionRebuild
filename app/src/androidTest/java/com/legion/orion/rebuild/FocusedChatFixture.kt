package com.legion.orion.rebuild

import android.app.Application
import android.os.Parcel
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** UI only. Simulate a stale focus and a closed target without closing any existing session. */
internal fun Instrumentation.runFocusedChatFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val project = initial.windows.first { it.title.contains("Orbit") && it.type == WindowType.Preview }.projectId
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withTimeout(240_000) {
                withContext(Dispatchers.Main) {
                    while (host.askOrionShortcut == null) delay(125)
                    val prefs = DesktopPrefs(host)
                    val original = store.windows.open(WindowType.Agent, project, "Orbit prior", background = true,
                        initialUi = mapOf(ASK_ORION to "1", "provider" to "Claude", "min" to "1"))
                    check(prefs.selectAssistant("Claude", original.id))
                    val focused = store.windows.open(WindowType.Agent, project, "Orbit focused",
                        initialUi = mapOf(ASK_ORION to "1", "provider" to "Codex", "view" to "chat"))
                    val snapshot = store.state.value
                    val pick = checkNotNull(snapshot.focusedConversation(original.id))
                    val stale = snapshot.copy(navigationVersion = snapshot.navigationVersion + 1)
                    check(!prefs.selectConversation(pick) { stale })
                    val reads = AtomicInteger()
                    check(!prefs.selectConversation(pick) {
                        if (reads.incrementAndGet() == 1) snapshot else snapshot.copy(activeId = null,
                            windows = snapshot.windows.filterNot { it.id == focused.id })
                    })
                    check(reads.get() == 2 && prefs.assistantProvider == "Claude")
                    val drafts = host.assistantEditors.drafts
                    val old = prefs.draftDestination(snapshot)
                    check(old.window == original.id)
                    drafts.edit(drafts.current, "Typed Orbit request", old)
                    val speech = LiveDraft("show desktop", origin = old)
                    val choice = drafts.reviewLive(speech, old, null) { false } as VoiceDecision.Choice
                    check(drafts.reviewLive(speech, old, choice) { true } == VoiceDecision.Opened)
                    check(host.askOrionShortcut?.invoke() == true)
                    report.putString("step", "Use focused chat")
                    while (prefs.assistantProvider != "Codex") delay(100)
                    val selected = prefs.draftDestination(store.state.value)
                    check(selected.window == focused.id && drafts.voiceDraft && drafts.current.value == speech.text)
                    check(drafts.needsReview(selected) && drafts.restorableText() == "Typed Orbit request")
                    report.putString("step", "Switch drafts")
                    while (drafts.voiceDraft) delay(100)
                    check(drafts.needsReview(selected) && drafts.current.value == "Typed Orbit request")
                    report.putString("step", "Switch drafts again")
                    while (!drafts.voiceDraft) delay(100)
                    check(drafts.origin == old && drafts.current.value == speech.text)
                    check(store.state.value.jobs == initial.jobs && store.state.value.windows == snapshot.windows)
                    report.putString("step", "Focused selection persisted. Two stale picks blocked. Both draft origins retained.")
                }
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

internal fun Instrumentation.runLookupRestoreFixture(spoken: Boolean = false, jobs: Boolean = false) {
    val marker = "SyntheticSpeech141"
    val saved = CompletableDeferred<Boolean>()
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val project = initial.windows.first { it.title.contains("Orbit") && it.type == WindowType.Preview }.projectId
        val action = if (jobs) (if (spoken) "orbit-spoken-jobs" else "orbit-typed-jobs")
            else if (spoken) "orbit-speech" else "orbit-lookup"
        val signal = targetContext.cacheDir.resolve("$action-recreate")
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
        val target = runBlocking(Dispatchers.Main) {
            val ui = mapOf(ASK_ORION to "1", "provider" to "Claude", "min" to "1")
            val first = store.windows.open(WindowType.Agent, project, "Review orbit", true, ui)
            val second = store.windows.open(WindowType.Agent, project, "Review orbit", true, ui)
            check(DesktopPrefs(activity).selectAssistant("Claude", first.id))
            if (spoken) {
                val drafts = activity.assistantEditors.drafts
                val destination = DesktopPrefs(activity).draftDestination(store.state.value)
                val command = if (jobs) "Find running jobs matching $marker" else "Find tasks matching $marker"
                drafts.appendDictation(drafts.current, command, destination)
                check(drafts.temporary && !drafts.needsReview(destination))
            } else if (jobs) {
                val drafts = activity.assistantEditors.drafts
                drafts.edit(drafts.current, "Find running jobs matching Orbit", DesktopPrefs(activity).draftDestination(store.state.value))
            }
            check(activity.askOrionShortcut?.invoke() == true)
            second
        }
        val seeded = store.state.value
        awaitStep("signal after filtering conversations") { signal.exists() }
        val monitor = addMonitor(MainActivity::class.java.name, null, false)
        try {
            runOnMainSync {
                if (spoken) activity.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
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
                activity.recreate()
            }
            val host = waitForMonitorWithTimeout(monitor, 30_000) as? MainActivity ?: error("No replacement")
            awaitStep("desktop restored") { host.askOrionShortcut != null }
            if (spoken) {
                check(runBlocking { withTimeout(10_000) { saved.await() } })
                runOnMainSync {
                    val drafts = host.assistantEditors.drafts
                    check(drafts.current.value.contains(marker) && drafts.restorableText().isEmpty())
                }
            }
        } finally {
            removeMonitor(monitor)
        }
        if (spoken || jobs) awaitStep("verify editor after recreation") {
            targetContext.cacheDir.resolve("$action-checked").exists()
        } else awaitStep("select second Review orbit result") {
            DesktopPrefs(activity).draftDestination(store.state.value).window == target.id
        }
        val final = store.state.value
        check(final.jobs == initial.jobs && final.windows == seeded.windows)
        report.putString("step", if (spoken) "Spoken search absent from saved state. Editor retained. No session or job changes."
            else if (jobs) "Typed job lookup recreated. No session or job changes."
            else "Restored search and selected second window without changing sessions or jobs.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Close only our synthetic chat after the operator opens the review. Never dispatch. */
internal fun Instrumentation.runArchiveReviewFixture(rebind: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.none { it.open && it.ui["min"] != "1" })
        val project = initial.windows.first { it.title.contains("Orbit") && it.type == WindowType.Preview }.projectId
        val signal = targetContext.cacheDir.resolve(if (rebind) "orbit-binding-review" else "orbit-archive-review")
        check(!signal.exists())
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main) {
            withTimeout(240_000) {
                while (host.askOrionShortcut == null) delay(125)
                val prefs = DesktopPrefs(host)
                val chat = store.windows.open(WindowType.Agent, project, "Orbit review", background = true,
                    initialUi = mapOf(ASK_ORION to "1", "provider" to "Claude", "min" to "1"))
                check(prefs.selectAssistant("Claude", chat.id))
                val dest = prefs.draftDestination(store.state.value)
                check(dest.window == chat.id)
                val drafts = host.assistantEditors.drafts
                drafts.edit(drafts.current, "Typed Orbit note", dest)
                val speech = LiveDraft("Find tasks matching Orbit", origin = dest.copy(window = null, route = null))
                val choice = drafts.reviewLive(speech, dest, null) { false } as VoiceDecision.Choice
                check(drafts.reviewLive(speech, dest, choice) { true } == VoiceDecision.Opened)
                check(host.askOrionShortcut?.invoke() == true)
                report.putString("step", "Open review then signal")
                while (!withContext(Dispatchers.IO) { signal.exists() }) delay(200)
                if (rebind) {
                    val bindings = com.legion.orion.rebuild.ui.AgentBindings(
                        targetContext.getSharedPreferences("agent-conversations", android.content.Context.MODE_PRIVATE))
                    val agent = com.legion.orion.rebuild.ui.Agent.Claude
                    val old = bindings.Writer(chat, agent)
                    check(bindings.bind(store.state.value, chat, agent, java.util.UUID.randomUUID().toString()))
                    check(!old.bind(store.state.value, java.util.UUID.randomUUID().toString()))
                } else store.windows.close(chat.id)
                val archived = prefs.draftDestination(store.state.value)
                check(archived.window == chat.id && archived.route?.open == rebind)
                if (rebind) check(archived == dest.copy(bindingRevision = dest.bindingRevision + 1))
                check(drafts.needsReview(archived) && drafts.current.value == speech.text)
                report.putString("step", "Cancel, edit voice, switch and edit typed")
                while (drafts.current.value == speech.text) delay(100)
                check(drafts.voiceDraft && drafts.current.value.contains("Orbit"))
                while (drafts.voiceDraft) delay(100)
                check(drafts.needsReview(archived))
                while (drafts.current.value == "Typed Orbit note") delay(100)
                check(drafts.current.value.contains("Orbit") && drafts.restorableText() == drafts.current.value)
                check(!drafts.staging && store.state.value.jobs == initial.jobs)
                check(store.state.value.windows.single { it.id == chat.id }.open == rebind)
                report.putString("step", if (rebind) "Same window rebound. Stale callback blocked. Both drafts editable." else "Same ID archived. Both drafts editable. No job or reopen.")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
