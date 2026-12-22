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
import com.legion.orion.rebuild.ui.VoicePermission
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.*

/** No Android permission request or microphone. Deliver the gate locally after a desktop change. */
internal fun Instrumentation.runLiveOriginFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { "Orbit" in it.title })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withTimeout(150_000) {
                withContext(Dispatchers.Main) {
                    while (activity.voiceDestination == null) delay(100)
                    val origin = checkNotNull(activity.voiceDestination).invoke()
                    val writer = DesktopPrefs(activity)
                    val next = if (origin.provider == "Codex") "Claude" else "Codex"
                    val gate = VoicePermission<LiveInput>()
                    check(gate.request(LiveInput(origin)) {})
                    check(writer.updateAssistantProvider(next))
                    val input = checkNotNull(gate.finish())
                    input.capture("show desktop")!!()
                    val draft = input.draft
                    val drafts = activity.assistantEditors.drafts
                    check(drafts.current.value.isEmpty() && !drafts.hasOther)
                    var active by mutableStateOf(true)
                    activity.addContentView(ComposeView(activity).apply {
                        setContent {
                            if (active) OrionTheme {
                                Surface {
                                    Column(Modifier.padding(top = 60.dp, start = 16.dp, end = 16.dp)) {
                                        LiveReview(activity, draft, clear = { input.clear() },
                                            end = { active = false; input.finish(false) },
                                            valid = { active && draft === input.draft })
                                    }
                                }
                            }
                        }
                    }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    report.putString("step", "End and review")
                    while (active) delay(100)
                    val selected = checkNotNull(activity.voiceDestination).invoke()
                    check(selected.provider == next && drafts.origin == origin && drafts.needsReview(selected))
                    check(drafts.current.value == "show desktop" && drafts.restorableText().isEmpty())
                    report.putString("step", "Run then Run now")
                    while (drafts.current.value.isNotEmpty()) delay(100)
                    check(store.state.value.jobs == initial.jobs && store.state.value.windows == initial.windows)
                    check(writer.updateAssistantProvider(origin.provider))
                }
            }
        }
        report.putString("step", "Live origin kept after provider switch. Local command consumed. No jobs or windows added.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
