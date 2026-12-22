package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.DraftFiles
import com.legion.orion.rebuild.ui.shell.ASSISTANT_ORIGIN
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.draftDestination
import com.legion.orion.rebuild.ui.shell.assistantTaskId
import kotlinx.coroutines.*

/** Only on an explicitly disposable Orbit clone. The operator presses Add draft and Run. */
internal fun Instrumentation.runChatStageFixture(handoff: Boolean = false, selection: Boolean = false, rebind: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val prefs = DesktopPrefs(targetContext)
        if (handoff || selection) runBlocking { check(prefs.updateAssistantProvider("Claude")) }
        check(prefs.assistantProvider == "Claude")
        val existing = store.windows.open(WindowType.Agent, null, "Orbit staging", background = true,
            initialUi = mapOf("provider" to "Claude", ASSISTANT_ORIGIN to "1", "min" to "1"))
        runBlocking { check(prefs.selectAssistant("Claude", existing.id)) }
        val writer = DesktopPrefs(targetContext)
        val delayed = prefs.draftSelection("Claude", "stale-draft")
        val handoffTicket = prefs.reserveHandoffSelection()
        runBlocking { check(writer.selectAssistant("Claude", "different-chat")) }
        check(!prefs.selectedReviewCurrent("Claude", existing.id))
        check(prefs.assistantSelection("Claude") == "different-chat")
        runBlocking { check(writer.selectAssistant("Claude", existing.id)) }
        check(prefs.selectedReviewCurrent("Claude", existing.id))
        runBlocking {
            // Returning to the same source must not revive an older selection.
            check(!delayed())
            check(!prefs.selectSavedHandoff(existing, com.legion.orion.rebuild.ui.shell.SavedHandoff(
                "Codex", "stale-target", handoffTicket)))
        }
        check(DesktopPrefs(targetContext).assistantSelection("Claude") == existing.id)
        check(DesktopPrefs(targetContext).assistantProvider == "Claude")
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val drafts = activity.assistantEditors.drafts
        val files = DraftFiles(targetContext.filesDir)
        fun awaitStep(name: String, ready: () -> Boolean) = runBlocking {
            report.putString("step", name)
            withTimeout(120_000) {
                while (!withContext(Dispatchers.Main) { ready() }) delay(100)
            }
        }
        fun compose(text: String) = runOnMainSync {
            check(!drafts.staging && drafts.current.value.isEmpty())
            val target = DesktopPrefs(activity).draftDestination(store.state.value)
            check(target.window == existing.id && target.provider == "Claude")
            drafts.edit(drafts.current, text, target)
            check(activity.askOrionShortcut?.invoke() == true)
        }
        awaitStep("preview") { activity.askOrionShortcut != null }
        if (rebind) {
            val model = runBlocking { com.legion.orion.rebuild.ui.WorkspaceViewModel.load(activity.application) }
            val other = store.windows.open(WindowType.Agent, null, "Orbit receipt", background = true,
                initialUi = mapOf("provider" to "Claude", ASSISTANT_ORIGIN to "1", "min" to "1"))
            val bindings = com.legion.orion.rebuild.ui.AgentBindings(
                targetContext.getSharedPreferences("agent-conversations", android.content.Context.MODE_PRIVATE))
            val agent = com.legion.orion.rebuild.ui.Agent.Claude
            val prompt = "Orbit synthetic receipt"
            awaitStep("Empty draft") { model.agentDraft(other.id).canStage }
            runOnMainSync {
                val target = prefs.draftDestination(other)
                drafts.edit(drafts.current, prompt, target)
                check(drafts.tryStage(target) { receipt ->
                    model.stageAssistantDraft(other, prefs.customAgent, null, prompt, receipt.bind(target),
                        existing = true, selection = prefs)
                })
                // Replace while the pending disk write still needs the main dispatcher to finish.
                check(drafts.staging)
                check(bindings.bind(store.state.value, other, agent, java.util.UUID.randomUUID().toString()))
            }
            awaitStep("Wait for receipt") { !drafts.staging }
            check(files.read(other.id) == prompt && drafts.current.value == prompt)
            check(drafts.savedBeforeChange && !drafts.unconfirmed && drafts.failedDestination?.window == other.id)
            check(DesktopPrefs(activity).assistantSelection("Claude") == existing.id)
            runOnMainSync { check(activity.askOrionShortcut?.invoke() == true) }
            awaitStep("Edit retained text") { drafts.current.value == prompt + "A" }
            check(drafts.failedDestination == null && files.read(other.id) == prompt)
            check(store.state.value.jobs == initial.jobs)
            report.putString("step", "Encrypted save verified. Changed destination skipped. Editing kept original copy.")
            return@runCatching
        }
        if (selection) {
            val source = prefs.draftDestination(store.state.value)
            val transcript = drafts.beginDictation(drafts.current, source)
            runOnMainSync { check(activity.askOrionShortcut?.invoke() == true) }
            waitForIdleSync()
            runBlocking { withContext(Dispatchers.Main) { check(writer.updateAssistantProvider("Codex")) } }
            runOnMainSync {
                check(prefs.assistantProvider == "Codex")
                transcript("show desktop")
                check(drafts.temporary && drafts.origin == source && drafts.restorableText().isEmpty())
                check(drafts.needsReview(prefs.draftDestination(store.state.value)))
            }
            awaitStep("Review command then Run now") { drafts.current.value.isEmpty() }
            check(store.state.value.jobs == initial.jobs && store.state.value.windows.size == initial.windows.size + 1)
            report.putString("step", "Late transcript reviewed on Codex, local command consumed, no jobs or chats added.")
            return@runCatching
        }
        val first = "Review Orbit changes"
        val second = "Explain Orbit layout"
        compose(first)
        awaitStep("Add draft") { !drafts.staging && drafts.current.value.isEmpty() }
        check(files.read(existing.id) == first)
        check(store.state.value.windows.size == initial.windows.size + 1 && store.state.value.jobs == initial.jobs)
        waitForIdleSync()
        compose(second)
        awaitStep("Run") { !drafts.staging && drafts.current.value.isEmpty() }
        val final = store.state.value
        val created = final.windows.single { it.id != existing.id && initial.windows.none { w -> w.id == it.id } }
        check(created.ui["provider"] == "Claude" && created.ui[ASSISTANT_ORIGIN] == "1")
        check(DesktopPrefs(activity).assistantSelection("Claude") == created.id)
        check(files.read(existing.id) == first && files.read(created.id) == second)
        check(final.jobs == initial.jobs && final.windows.size == initial.windows.size + 2)
        check(final.windows.none { it.ui.values.any { value -> first in value || second in value } })
        report.putString("step", "Two separate encrypted drafts, existing text preserved, no jobs added.")
        if (handoff) {
            waitForIdleSync()
            runOnMainSync { check(activity.askOrionShortcut?.invoke() == true) }
            awaitStep("Hand off to Codex") {
                drafts.handoff == null && DesktopPrefs(activity).assistantProvider == "Codex"
            }
            val linked = store.state.value
            val target = linked.windows.single { next -> final.windows.none { it.id == next.id } }
            check(target.ui["provider"] == "Codex" && target.assistantTaskId == created.assistantTaskId)
            check(DesktopPrefs(activity).assistantSelection("Codex") == target.id)
            val edited = "OrbitHandoff131"
            check(files.read(target.id) == edited && files.read(created.id) == second && files.read(existing.id) == first)
            check(linked.jobs == initial.jobs && linked.windows.size == initial.windows.size + 3)
            check(linked.windows.none { it.ui.values.any { value -> edited in value } })
            report.putString("step", "Three durable drafts, handoff linked, no source edits, no jobs added.")
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
