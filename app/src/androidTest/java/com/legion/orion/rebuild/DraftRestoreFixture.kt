package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.legion.orion.rebuild.ui.shell.*

/** Fresh stores and Android parcel boundaries, without killing the shared emulator process. */
private class DraftOwner(saved: Bundle? = null) : SavedStateRegistryOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = controller.savedStateRegistry

    init {
        controller.performRestore(saved)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    val drafts = ViewModelProvider(this, SavedStateViewModelFactory(null, this))[AssistantEditors::class.java].drafts

    fun restore(measure: (Int) -> Unit = {}): DraftOwner {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().also(controller::performSave))
            val bytes = parcel.marshall()
            measure(bytes.size)
            for (marker in listOf("TemporaryVoice", "TemporaryFilter", "TemporaryDictation", "TemporaryEndpoint")) {
                check(bytes.toString(Charsets.UTF_16LE).contains(marker).not())
                check(bytes.toString(Charsets.UTF_8).contains(marker).not())
            }
            parcel.setDataPosition(0)
            return DraftOwner(requireNotNull(parcel.readBundle(javaClass.classLoader)))
        } finally {
            parcel.recycle()
            close()
        }
    }

    fun close() {
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
    }
}

internal fun Instrumentation.runDraftRestoreFixture() {
    val report = Bundle()
    val result = runCatching {
        val outcome = java.util.concurrent.FutureTask {
            val first = DraftOwner()
            val old = DraftDestination("Orion", "chat", "local", "TemporaryEndpoint", "orbit", 1L)
            val next = old.copy(provider = "Codex", window = "other", project = "other", connectionRevision = 2L)
            with(first.drafts) {
                edit(current, "TypedOrbit", old)
                val choice = review("TemporaryVoice", old, null) { true } as VoiceDecision.Choice
                check(review("TemporaryVoice", old, choice) { true } == VoiceDecision.Opened)
                check(voiceDraft && hasOther)
                projectPicker = ProjectPicker(
                    emptyList(), "TemporaryFilter",
                    ProjectPrompt("Orion", "Test", current.value, null),
                )
            }
            val second = first.restore()
            with(second.drafts) {
                check(projectPicker == null && projectReview == null)
                check(current.value == "TypedOrbit" && !voiceDraft && !hasOther && origin == null)
                edit(current, "TypedOrbit edited", next)
                check(needsReview(old) && needsReview(next))
                appendDictation(current, "TemporaryDictation", next)
                check(current.value == "TypedOrbit edited TemporaryDictation" && temporary)
            }
            val third = second.restore()
            check(third.drafts.current.value.isEmpty() && !third.drafts.hasOther)
            val boundary = "a".repeat(MAX_RESTORE_UNITS - 2) + "🚀"
            third.drafts.edit(third.drafts.current, boundary, old)
            val fourth = third.restore { size ->
                report.putInt("boundaryBytes", size)
                check(size < 72 * 1024)
            }
            check(fourth.drafts.current.value == boundary && !fourth.drafts.omittedOnRestore)
            val huge = "Orbit".repeat(200_000)
            fourth.drafts.edit(fourth.drafts.current, huge, next)
            check(fourth.drafts.current.value == huge)
            val fifth = fourth.restore { size ->
                report.putInt("oversizeBytes", size)
                check(size < 4096)
            }
            check(fifth.drafts.current.value.isEmpty() && fifth.drafts.omittedOnRestore)
            fifth.drafts.edit(fifth.drafts.current, "new text", next)
            check(!fifth.drafts.omittedOnRestore && fifth.drafts.restorableText() == "new text")
            fifth.close()
            true
        }
        runOnMainSync(outcome)
        check(outcome.get())
    }
    report.putString("restore", result.exceptionOrNull()?.stackTraceToString()?.take(1100)
        ?: "Four parcel restores passed. Typed text needs review. Live and dictated text excluded.")
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Populate the real Ask Orion field on a synthetic emulator. No clipboard or provider. */
internal fun Instrumentation.runLargeComposerFixture() {
    val report = Bundle()
    val outcome = runCatching {
        check(android.os.Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = com.legion.orion.rebuild.shell.ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.any { it.title.contains("Orbit") })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val activity = startActivitySync(android.content.Intent(targetContext, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val end = android.os.SystemClock.uptimeMillis() + 150_000
        fun awaitUi(condition: () -> Boolean) {
            while (android.os.SystemClock.uptimeMillis() < end) {
                val test = java.util.concurrent.FutureTask { condition() }
                runOnMainSync(test)
                if (test.get()) return
                Thread.sleep(250)
            }
            error("Open Preview desktop UI and clear each synthetic draft.")
        }
        awaitUi { activity.askOrionShortcut != null }
        val destination = DraftDestination("Codex", null, "", "")
        for (size in listOf(MAX_RESTORE_UNITS + 1, com.legion.orion.rebuild.ui.MAX_AGENT_DRAFT_UNITS + 1)) {
            val text = "x".repeat(size - 2) + "🚀"
            awaitUi {
                val drafts = activity.assistantEditors.drafts
                check(drafts.current.value.isEmpty() && !drafts.hasOther)
                if (size == MAX_RESTORE_UNITS + 1) check(activity.askOrionShortcut?.invoke() == true)
                drafts.edit(drafts.current, text, destination)
                check(drafts.current.value == text && drafts.restorableText().isEmpty())
                true
            }
            awaitUi { activity.assistantEditors.drafts.current.value.isEmpty() }
        }
        check(store.state.value.jobs == before.jobs && store.state.value.windows == before.windows)
    }
    report.putString("large", outcome.exceptionOrNull()?.toString() ?: "Both drafts cleared. No jobs or window changes.")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
