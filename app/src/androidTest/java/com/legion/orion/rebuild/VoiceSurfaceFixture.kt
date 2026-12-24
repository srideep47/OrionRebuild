package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Physical QA gesture test with invented sound levels and captions. No media, accounts, keys, device permissions or model calls. */
internal fun Instrumentation.runVoiceSurfaceFixture() {
    val report = Bundle()
    val outcome = runCatching {
        val shell = ShellStore.get(targetContext).state.value
        check(shell.jobs.none { it.active } && shell.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CountDownLatch(1)
        val events = mutableListOf<String>()
        val mic = MutableStateFlow(0f)
        val voice = MutableStateFlow(0f)
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    var muted by remember { mutableStateOf(false) }
                    var source by remember { mutableStateOf(Vision.Off) }
                    var control by remember { mutableStateOf(false) }
                    var stage by remember { mutableStateOf(true) }
                    var down by remember { mutableStateOf(true) }
                    var caption by remember { mutableStateOf("") }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        val reply = "The build passed. Two files changed, and the login screen now keeps your text when you rotate the phone. Do you want me to open the preview?"
                        while (true) {
                            // Four seconds of you, then Orion answers word by word.
                            caption = ""
                            repeat(40) { mic.value = .25f + .6f * Random.nextFloat(); delay(100) }
                            mic.value = 0f
                            delay(500)
                            reply.split(' ').forEach { word ->
                                caption = (caption + " " + word).trim()
                                repeat(2) { voice.value = .3f + .6f * Random.nextFloat(); delay(95) }
                            }
                            voice.value = 0f
                            delay(4000)
                        }
                    }
                    val mute = { muted = !muted; events.add(if (muted) "mute" else "unmute"); Unit }
                    val select = { next: Vision -> source = next; if (next == Vision.Screen) stage = false; events.add(next.name); Unit }
                    LiveMorph(stage, down) { LiveStage("Live", muted, source, FrameState.Queued, null, mic, voice, caption,
                        LiveDraft().append("Did the build pass?"), keyboardOnly = false, controlling = control, muteFocus = focus,
                        minimize = { stage = false }, toggleMute = mute, select = select, toggleControl = { control = !control },
                        send = { events.add("sent"); true }, end = { done.countDown() }) { Text("Test draft for review") } }
                    if (!stage) Box(Modifier.fillMaxSize(), contentAlignment = if (down) Alignment.BottomCenter else Alignment.TopCenter) {
                        LivePill(Modifier, "Live", source, FrameState.Queued, muted, control, false, "", focus, mute, select,
                            { control = !control }, { done.countDown() }, down, { down = !down }, { stage = true }, null, false, "",
                            { events.add("sent"); true }, caption, mic, voice)
                    }
                }
            }
        }
        check(done.await(160, TimeUnit.SECONDS))
        report.putString("actions", events.joinToString())
        check(events.containsAll(listOf("mute", "unmute", "Screen", "Off")) && events.count { it == "mute" } == events.count { it == "unmute" })
    }
    outcome.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(400)) }
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
