package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

internal fun Instrumentation.runReadingConflictFixture(routeTest: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.pendingInterruptions().isEmpty())
        check(before.windows.any { "Orbit" in it.title } && before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main.immediate) {
            withTimeout(180_000) {
                val done = CompletableDeferred<Unit>()
                val slot = host.liveControls
                var releases by mutableIntStateOf(0)
                var starts by mutableIntStateOf(0)
                var requests by mutableIntStateOf(0)
                var route: LiveFocusEvents? = null
                var abandoned by mutableIntStateOf(0)
                val focus = LiveAudioFocus { interrupt ->
                    val events = LiveFocusEvents(interrupt)
                    route = events
                    events.acquire({}, {}, { true }, { abandoned++ })
                }
                val reader = ResultSpeech(slot, focus) {
                    object : ResultSpeaker {
                        override fun play(text: String, started: () -> Unit, finished: (String?) -> Unit) = started()
                        override fun release() { releases++ }
                    }
                }
                val panel = ComposeView(host)
                host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                panel.setContent {
                    OrionTheme {
                        Row(Modifier.width(320.dp).padding(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(if (reader.active) "Reading" else "Idle")
                                PillButton("Narrate", { reader.read("Synthetic") })
                                Text("Releases $releases")
                                if (routeTest) {
                                    PillButton("Disconnect", { route?.noisy() })
                                    Text("Abandoned $abandoned")
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                PillButton("Try voice", {
                                    requests++
                                    if (slot.conflict() == null) starts++
                                })
                                Text("Starts $starts")
                                if (routeTest) {
                                    PillButton("Duck", { route?.focus(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) })
                                    PillButton("Gain", { route?.focus(android.media.AudioManager.AUDIOFOCUS_GAIN) })
                                }
                                PillButton("Finish test", { done.complete(Unit) })
                            }
                        }
                    }
                }
                done.await()
                if (routeTest) check(requests == 0 && starts == 0 && releases == 2)
                else check(requests == 3 && starts == 1 && releases == 1)
                check(abandoned == releases)
                check(!reader.active && !slot.busy() && slot.prompt == null)
                check(store.state.value.jobs == before.jobs && store.state.value.windows == before.windows)
            }
        }
        report.putString("step", if (routeTest) "Synthetic disconnect and duck released both leases."
            else "Keep and stop verified. Only explicit retry admitted. No media opened.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
