package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.DraftFiles
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*

/** Operator drives the real picker. Only synthetic editors, no permission or provider requests. */
internal fun Instrumentation.runProjectContinuityFixture(stage: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        var host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun awaitStep(name: String, ready: () -> Boolean) = runBlocking {
            report.putString("step", name)
            withTimeout(120_000) {
                while (!withContext(Dispatchers.Main) { ready() }) delay(100)
            }
        }
        fun recreate() {
            val monitor = addMonitor(MainActivity::class.java.name, null, false)
            try {
                runOnMainSync { host.recreate() }
                host = waitForMonitorWithTimeout(monitor, 30_000) as? MainActivity ?: error("No new host")
                awaitStep("desktop restored") { host.askOrionShortcut != null }
            } finally {
                removeMonitor(monitor)
            }
        }
        awaitStep("preview") { host.askOrionShortcut != null }
        val drafts = host.assistantEditors.drafts
        runOnMainSync {
            check(drafts.current.value.isEmpty() && !drafts.hasOther)
            val destination = DesktopPrefs(host).draftDestination(initial)
            if (stage) check(destination.provider == "Claude")
            drafts.edit(drafts.current, "Typed Orbit note", destination)
            val words = "Review Orbit history"
            val choice = drafts.review(words, destination, null) { true } as VoiceDecision.Choice
            check(drafts.review(words, destination, choice) { true } == VoiceDecision.Opened)
            check(host.askOrionShortcut?.invoke() == true)
        }
        awaitStep("filter") { drafts.projectPicker?.filter == "Orbit" }
        val picker = requireNotNull(drafts.projectPicker)
        val prompt = requireNotNull(picker.prompt)
        recreate()
        check(host.assistantEditors.drafts === drafts && drafts.projectPicker === picker && picker.filter == "Orbit")
        if (!stage) awaitStep("filter focus after recreation") { picker.filter == "Orbitt" }
        awaitStep("choose project") { drafts.projectReview != null }
        val review = requireNotNull(drafts.projectReview)
        check(review == prompt.draft(review.project) && review.text == "Review Orbit history")
        recreate()
        check(drafts.projectReview === review && drafts.projectPicker == null)
        if (stage) {
            check(review.project.name.startsWith("Orbit") && review.provider == "Claude")
            val reader = DesktopPrefs(host)
            val writer = DesktopPrefs(host)
            check(reader.projectReviewCurrent(review))
            try {
                runBlocking { check(writer.updateAssistantProvider("Codex")) }
                check(!reader.projectReviewCurrent(review))
            } finally {
                runBlocking { check(writer.updateAssistantProvider(review.provider)) }
            }
            check(reader.projectReviewCurrent(review))
            // Target the same semantic button twice. A second coordinate tap could hit
            // an unrelated control in the newly opened chat after a fast transition.
            report.putString("step", "confirm twice")
            val button = runBlocking {
                withTimeout(30_000) {
                    var found: AccessibilityNodeInfo? = null
                    while (found == null) {
                        delay(200)
                        val root = uiAutomation.rootInActiveWindow ?: continue
                        if (root.packageName != targetContext.packageName) continue
                        // Compose exposes virtual nodes. Text search on the host view may
                        // return nothing, so inspect the active accessibility tree directly.
                        fun locate(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                            if (node.text?.toString() == "Create draft" && node.isVisibleToUser) {
                                return generateSequence(node) { it.parent }.firstOrNull {
                                    it.isClickable && it.isEnabled && it.isVisibleToUser
                                }
                            }
                            for (index in 0 until node.childCount) {
                                val child = node.getChild(index) ?: continue
                                locate(child)?.let { return it }
                            }
                            return null
                        }
                        found = locate(root)
                    }
                    found
                }
            }
            check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            report.putBoolean("secondActionAccepted", button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitStep("stage one draft") { store.state.value.windows.size > initial.windows.size }
            val created = store.state.value.windows.single { candidate -> initial.windows.none { it.id == candidate.id } }
            check(created.type == WindowType.Agent && created.projectId == review.project.id)
            check(created.ui["provider"] == review.provider && created.ui[ASSISTANT_ORIGIN] == "1")
            check(created.ui.values.none { it.contains(review.text) })
            val model = runBlocking { WorkspaceViewModel.load(host.application) }
            awaitStep("editor loaded") {
                val draft = model.agentDraft(created.id)
                val text by draft
                draft.loaded && text == review.text && draft.saveIssue == null
            }
            val files = DraftFiles(targetContext.filesDir)
            runBlocking {
                withTimeout(15_000) {
                    while (files.read(created.id) != review.text) delay(100)
                }
                delay(800)
            }
            val final = store.state.value
            check(final.windows.size == initial.windows.size + 1 && final.jobs == initial.jobs)
            check(final.windows.filterNot { it.id == created.id } == initial.windows)
            check(drafts.projectReview == null && drafts.current.value.isEmpty() && drafts.hasOther)
            check(DesktopPrefs(host).assistantSelection(review.provider) == created.id)
            report.putString("step", "One project draft, encrypted readback matched, no other window or job changes.")
            return@runCatching
        }
        awaitStep("cancel and edit") { drafts.projectReview == null && drafts.current.value == "Review Orbit historyX" }
        awaitStep("switch drafts") { drafts.current.value == "Typed Orbit note" && !drafts.voiceDraft }
        check(store.state.value.windows == initial.windows && store.state.value.jobs == initial.jobs)
        report.putString("step", "Filter and review retained across two recreations. Cancel, focus and switch passed. No dispatch.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
