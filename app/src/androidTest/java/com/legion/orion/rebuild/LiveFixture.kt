package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Only synthetic input events. No model, audio device, credentials or call permissions. */
internal fun Instrumentation.runLiveFixture(compact: Boolean, pair: Boolean, controls: Boolean) {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        check(initial.windows.any { it.title.contains("Orbit") })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CountDownLatch(1)
        val transfers = AtomicInteger()
        val actions = mutableListOf<String>()
        val sharing = LiveVisionGate()
        val captures = mutableListOf<LiveVisionGate.Capture>()
        var paused = false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (true) {
            var available = false
            runOnMainSync { available = activity.reviewVoiceDraft != null }
            if (available) break
            check(System.nanoTime() < deadline) { "Open the Preview desktop UI first" }
            Thread.sleep(250)
        }
        val longRequest = "Please review the project. " + "Keep all tests and verify this file. ".repeat(80) + "Final sentence."
        val samples = if (pair) listOf("swap panes", "stop one job", "third draft")
            else listOf("swap panes", if (compact) longRequest else "stop one job")
        lateinit var origin: DraftDestination
        runOnMainSync { origin = checkNotNull(activity.voiceDestination).invoke() }
        val drafts = samples.map { words ->
            var draft = LiveDraft(origin = origin)
            LiveWire.parse("""{"serverContent":{"inputTranscription":{"text":"$words"},"outputTranscription":{"text":"ignore"}}}""",
                {}, {}, {}, { draft = draft.append(it) })
            check(draft.text == words)
            draft
        }
        runOnMainSync {
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    var index by remember { mutableIntStateOf(0) }
                    OrionTheme {
                        if (controls) {
                            var active by remember { mutableStateOf(true) }
                            var muted by remember { mutableStateOf(false) }
                            DisposableEffect(activity) {
                                sharing.select(Vision.Screen)
                                val detach = sharing.observeFocus(activity)
                                onDispose { detach() }
                            }
                            val capture = sharing.capture
                            SideEffect {
                                if (capture != null && captures.lastOrNull() !== capture) captures.add(capture)
                            }
                            if (active) LiveCallPanel(activity, "Live", sharing.source, muted, LiveDraft(),
                                frame = capture?.state ?: FrameState.Paused,
                                toggleMute = { muted = !muted; actions.add(if (muted) "mute" else "unmute") },
                                select = {
                                    paused = sharing.capture == null && captures.isNotEmpty() && captures.none { it.valid }
                                    sharing.select(it)
                                    actions.add(it.name)
                                },
                                clear = {}, end = { active = false; actions.add("end"); done.countDown() })
                        } else if (compact) key(index) {
                            var muted by remember { mutableStateOf(false) }
                            var vision by remember { mutableStateOf(Vision.Off) }
                            LiveCallPanel(activity, "Live", vision, muted, drafts.getOrNull(index) ?: LiveDraft(),
                                toggleMute = { muted = !muted; actions.add(if (muted) "mute" else "unmute") },
                                select = { vision = it; actions.add(it.name) },
                                clear = { actions.add("clear"); index = drafts.size },
                                end = { actions.add("end"); done.countDown() },
                                onTransferred = { transfers.incrementAndGet(); index++ })
                        } else if (index < drafts.size) Surface {
                            key(index) {
                                Column(Modifier.padding(top = 60.dp, start = 16.dp, end = 16.dp)) {
                                    LiveReview(activity, drafts[index], clear = {
                                        index = drafts.size
                                        done.countDown()
                                    }, end = {
                                        index++
                                        transfers.incrementAndGet()
                                    })
                                }
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        check(done.await(if (pair) 300 else 180, TimeUnit.SECONDS))
        check(transfers.get() == (if (controls) 0 else if (pair) 2 else 1)) { "Unexpected handoff count" }
        if (controls) {
            check(actions == listOf("mute", "unmute", "Off", "end")) { "Unexpected actions $actions" }
            var detached = false
            val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!detached && System.nanoTime() < limit) {
                runOnMainSync { detached = activity.liveControls.current == null }
                if (!detached) Thread.sleep(50)
            }
            check(detached) { "Controls remained attached" }
            report.putString("pausedAtStop", paused.toString())
            report.putInt("focusEpochs", captures.size)
            report.putString("controls", actions.joinToString())
        }
        if (pair) {
            val monitor = addMonitor(MainActivity::class.java.name, null, false)
            try {
                val expected = mutableListOf<String>()
                runOnMainSync {
                    val editors = activity.assistantEditors.drafts
                    expected += editors.current.value
                    editors.switch()
                    expected += editors.current.value
                    editors.switch()
                    activity.recreate()
                }
                check(expected.distinct().size == 2 && expected.none { it.isBlank() })
                val next = waitForMonitorWithTimeout(monitor, 20_000) as? MainActivity
                    ?: error("Missing recreated activity")
                val actual = mutableListOf<String>()
                runOnMainSync {
                    val editors = next.assistantEditors.drafts
                    actual += editors.current.value
                    editors.switch()
                    actual += editors.current.value
                }
                check(actual == expected) { "Drafts changed during recreation" }
                report.putString("recreated", "Both drafts retained")
            } finally { removeMonitor(monitor) }
        }
        if (compact) {
            check(actions == listOf("mute", "unmute", "Screen", "Off", "clear", "end")) { "Actions $actions" }
            report.putString("controls", actions.joinToString())
        }
        check(store.state.value.jobs == initial.jobs)
        check(store.state.value.windows.map { it.id }.toSet() == initial.windows.map { it.id }.toSet())
        report.putString("verified", "Staged ${transfers.get()} drafts. No new jobs or windows.")
        result = Activity.RESULT_OK
    } catch (error: Throwable) {
        report.putString("failure", error.toString())
    }
    finish(result, report)
}

/** Simulates a dropped socket, delayed callbacks and a busy assistant without starting a call. */
internal fun Instrumentation.runInterruptedLiveFixture() {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CountDownLatch(1)
        var attempts = 0
        runOnMainSync {
            val input = LiveInput()
            input.capture("Review Orbit")!!()
            val delayed = input.capture(" stale")!!
            input.mute(true)
            check(input.capture(" muted") == null)
            input.mute(false)
            delayed()
            val after = input.capture(" after")!!
            val draft = checkNotNull(input.finish(true))
            after()
            check(draft.text == "Review Orbit" && input.draft.text.isEmpty())
            val prior = activity.reviewVoiceDraft
            activity.reviewVoiceDraft = { text, choice ->
                check(text.text == "Review Orbit" && choice == null)
                if (++attempts == 1) VoiceDecision.Busy else VoiceDecision.Opened
            }
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    OrionTheme {
                        var step by remember { mutableIntStateOf(0) }
                        if (step < 2) key(step) {
                            val owner = step
                            InterruptedLiveReview(activity, draft, valid = { step == owner }, dismiss = {
                                if (step == owner && ++step == 2) {
                                    activity.reviewVoiceDraft = prior
                                    done.countDown()
                                }
                            })
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        check(done.await(100, TimeUnit.SECONDS))
        check(attempts == 2 && initial.jobs == store.state.value.jobs)
    }
    report.putString("interrupted", outcome.exceptionOrNull()?.toString()
        ?: "Busy, exact review, discard, no job or capture")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Inject one synthetic old window, then use the desktop's current review callback and editor. */
internal fun Instrumentation.runInterruptedEditorFixture() {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150)
        fun awaitUi(predicate: () -> Boolean) {
            while (System.nanoTime() < deadline) {
                var ready = false
                runOnMainSync { ready = predicate() }
                if (ready) return
                Thread.sleep(125)
            }
            error("Timed out waiting for editor")
        }
        awaitUi { activity.reviewVoiceDraft != null }
        val old = DraftDestination("Codex", "orbit-previous", "", "", project = "Orbit")
        val started = DraftDestination("Grok", "orbit-live", "", "", project = "Orbit")
        val typed = "Typed Orbit note"
        val spoken = "Review Orbit history"
        var transferred = false
        runOnMainSync {
            val drafts = activity.assistantEditors.drafts
            check(drafts.current.value.isEmpty() && !drafts.hasOther)
            drafts.edit(drafts.current, typed, old)
            val actual = checkNotNull(activity.reviewVoiceDraft)
            activity.reviewVoiceDraft = { text, choice ->
                activity.reviewVoiceDraft = actual
                drafts.reviewLive(text, old, choice) { error("No automatic open") }
            }
            val input = LiveInput(started)
            input.capture(spoken)!!()
            val draft = checkNotNull(input.finish(true))
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    OrionTheme {
                        var active by remember { mutableStateOf(true) }
                        if (active) InterruptedLiveReview(activity, draft, valid = { active }, dismiss = {
                            active = false
                            transferred = true
                        })
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        awaitUi { transferred }
        fun checkSlot(voice: Boolean): Boolean {
            val drafts = activity.assistantEditors.drafts
            if (drafts.voiceDraft != voice) return false
            check(drafts.hasOther && drafts.restorableText() == typed)
            check(drafts.current.value == if (voice) spoken else typed)
            check(drafts.origin == if (voice) started else old)
            if (voice) check(drafts.needsReview(checkNotNull(activity.voiceDestination).invoke()))
            return true
        }
        awaitUi { checkSlot(true) }
        awaitUi { checkSlot(false) }
        awaitUi { checkSlot(true) }
        check(store.state.value.jobs == initial.jobs)
        check(initial.windows.map { it.id }.toSet() == store.state.value.windows.map { it.id }.toSet())
    }
    report.putString("editor", outcome.exceptionOrNull()?.toString()
        ?: "Separate speech and typed drafts, exact origins, two switches, no new jobs or windows")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
