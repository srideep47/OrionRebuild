package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

internal fun Instrumentation.runLiveLandscapeFixture(resize: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.any { "Orbit" in it.title })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main.immediate) {
            withTimeout(180_000) {
                while (host.reviewVoiceDraft == null) delay(100)
                val origin = checkNotNull(host.voiceDestination).invoke()
                val editors = host.assistantEditors.drafts
                check(editors.current.value.isEmpty() && !editors.hasOther)
                val typed = "Orbit typed"
                editors.edit(editors.current, typed, origin)
                val input = LiveInput(origin)
                val sample = "Orbit synthetic review. ".repeat(320).take(7168)
                input.capture(sample)!!()
                val events = mutableListOf<String>()
                var stacked by mutableStateOf(false)
                var active by mutableStateOf(true)
                var muted by mutableStateOf(false)
                var vision by mutableStateOf(Vision.Screen)
                val panel = ComposeView(host)
                host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                panel.setContent {
                    if (active) OrionTheme {
                        val draft = input.draft
                        Column(Modifier.safeDrawingPadding()) {
                            CompositionLocalProvider(LocalDensity provides Density(1.65f, 1.3f)) {
                                Box(if (stacked) Modifier.size(380.dp, 365.dp) else Modifier.size(600.dp, 180.dp)) {
                                    LiveCallPanel(host, "Live", vision, muted, draft,
                                        toggleMute = {
                                            muted = !muted
                                            input.mute(muted)
                                            events += if (muted) "mute" else "unmute"
                                        }, select = { vision = it; events += it.name },
                                        clear = { input.clear(origin); events += "clear" },
                                        end = { input.finish(false); active = false; events += "end" },
                                        validDraft = { active && input.draft === draft },
                                        frame = FrameState.Throttled)
                                }
                                if (resize) PillButton(if (stacked) "Wide" else "Narrow", {
                                    stacked = !stacked
                                    events += if (stacked) "narrow" else "wide"
                                })
                                PillButton("Append fragment", {
                                    input.capture("!")?.invoke()
                                    events += "append"
                                })
                            }
                        }
                    }
                }
                while (active) delay(100)
                if (resize) check(events == listOf("narrow", "wide", "narrow", "append", "wide", "clear", "end")) { events.toString() }
                else check(events == listOf("mute", "unmute", "append", "Off", "clear", "end")) { events.toString() }
                check(editors.current.value == typed && !editors.hasOther && !editors.temporary)
                check(store.state.value.jobs == before.jobs && store.state.value.windows == before.windows)
            }
        }
        report.putString("step", "Simulated landscape call ended, typed draft intact. No capture.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
