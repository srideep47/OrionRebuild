package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import androidx.compose.material3.Text
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Stream faster than search sampling and verify every committed composition. */
internal fun Instrumentation.runLiveSearchFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val before = shell.state.value
        check(before.jobs.none { it.active } && before.windows.any { "Orbit" in it.title })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main.immediate) {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val done = CompletableDeferred<Unit>()
            var checked = 0
            panel.setContent {
                var key by remember { mutableStateOf("one") }
                var query by remember { mutableStateOf("beacon") }
                var length by remember { mutableIntStateOf(0) }
                val slice = remember(key, length) {
                    val text = "beacon " + "x".repeat(20000 + length) + if (length >= 20) " tail" else ""
                    ChatTranscriptSlice(listOf(AgentText(key, text, false)), false, false)
                }
                val hits = rememberLiveTranscriptHits(slice, query)
                val latest by rememberUpdatedState(hits)
                Text(hits?.firstOrNull()?.preview() ?: "Pending")
                SideEffect {
                    if (length > 0 && key == "one" && query == "beacon") {
                        checked++
                        if (hits?.singleOrNull()?.key != "one") done.completeExceptionally(IllegalStateException("match flicker"))
                    }
                    if (hits?.any { it.key != key || !it.stillMatches(slice.messages, query) } == true)
                        done.completeExceptionally(IllegalStateException("stale hit"))
                }
                LaunchedEffect(Unit) {
                    snapshotFlow { latest }.first { it?.size == 1 }
                    repeat(30) {
                        withFrameNanos { }
                        length++
                    }
                    query = "tail"
                    snapshotFlow { latest }.first { it?.singleOrNull()?.preview()?.endsWith("tail") == true }
                    key = "two"
                    snapshotFlow { latest }.first { it?.singleOrNull()?.key == "two" }
                    done.complete(Unit)
                }
            }
            withTimeout(30000) { done.await() }
            check(checked >= 20)
            check(shell.state.value.jobs == before.jobs && shell.state.value.windows == before.windows)
            panel.disposeComposition()
            report.putInt("verifiedFrames", checked)
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
