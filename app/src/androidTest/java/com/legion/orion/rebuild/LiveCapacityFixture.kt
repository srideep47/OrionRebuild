package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

internal fun Instrumentation.runLiveCapacityFixture() {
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
                var cleared = false
                var active by mutableStateOf(true)
                val panel = ComposeView(host)
                host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                panel.setContent {
                    if (active) OrionTheme {
                        val draft = input.draft
                        Surface(Modifier.wrapContentWidth(androidx.compose.ui.Alignment.Start).padding(top = 60.dp).width(280.dp)) {
                            Column(Modifier.height(280.dp).padding(6.dp)) {
                                Row {
                                    PillButton("Fill", { input.capture("x".repeat(draft.remaining))!!() })
                                    PillButton("Add", { input.capture("!")!!() })
                                    PillButton("Refill", { input.capture(sample)!!() })
                                }
                                LiveReview(host, draft, clear = {
                                    cleared = draft.full && editors.current.value == typed
                                    input.clear(origin)
                                }, end = { active = false; input.finish(false) },
                                    valid = { active && draft === input.draft })
                            }
                        }
                    }
                }
                while (active) delay(100)
                check(cleared && editors.current.value == sample + "!")
                check(editors.temporary && editors.hasOther && editors.restorableText() == typed)
                check(store.state.value.jobs == before.jobs && store.state.value.windows == before.windows)
            }
        }
        report.putString("step", "Overflow cleared, updated voice draft opened separately, typed draft intact.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
