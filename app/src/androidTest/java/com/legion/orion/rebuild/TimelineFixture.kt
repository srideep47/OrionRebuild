package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*

/** Check measured end and intentional reading positions with synthetic rows. */
internal fun Instrumentation.runTimelineFixture() {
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
            for (compact in listOf(false, true)) {
                val list = LazyListState()
                var lines by mutableIntStateOf(65)
                var extra by mutableIntStateOf(0)
                var enabled by mutableStateOf(true)
                var current: TimelineFollow? = null
                panel.setContent {
                    OrionTheme {
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            Box(if (compact) Modifier.size(310.dp, 240.dp) else Modifier.fillMaxSize()) {
                                val follow = rememberTimelineFollow(list, true, enabled)
                                SideEffect { current = follow }
                                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp)) {
                                    item { Text("Orbit question") }
                                    item { Text((1..lines).joinToString("\n") { "Line $it" }) }
                                    if (extra >= 1) item { UnsentMessage(UserMessage("a", "Backup"), dismiss = {}) {} }
                                    if (extra >= 2) item { UnsentMessage(UserMessage("b", "Unsent")) {} }
                                    if (extra >= 3) item { Text("Complete") }
                                    if (extra >= 4) item { Text("Next turn") }
                                }
                            }
                        }
                    }
                }
                suspend fun awaitState(step: String, test: () -> Boolean) {
                    repeat(160) {
                        delay(32)
                        if (test()) return
                    }
                    error("$step compact=$compact")
                }
                fun atEnd() = !list.canScrollForward && list.canScrollBackward && list.layoutInfo.totalItemsCount == extra + 2
                awaitState("long reply") { atEnd() }
                val initial = list.firstVisibleItemScrollOffset
                lines += 30
                awaitState("stream") { atEnd() && list.firstVisibleItemScrollOffset > initial }
                val controller = checkNotNull(current)
                controller.reveal(0)
                awaitState("search") { controller.canJump && !list.canScrollBackward }
                extra = 2
                lines += 20
                awaitState("queue") { list.layoutInfo.totalItemsCount == 4 }
                delay(250)
                check(!list.canScrollBackward && controller.canJump)
                controller.latest()
                awaitState("jump to unsent") { atEnd() }
                enabled = false
                awaitState("disable") { current !== controller }
                delay(150)
                extra = 3
                awaitState("off") { current!!.canJump }
                current!!.latest()
                awaitState("one jump") { atEnd() }
                delay(150)
                extra = 4
                awaitState("still off") { current!!.canJump }
                enabled = true
                awaitState("enable") { atEnd() }
                check(list.layoutInfo.visibleItemsInfo.last().index == 5)
            }
            check(shell.state.value.jobs == before.jobs && shell.state.value.windows == before.windows)
        }
        report.putString("step", "Normal and compact follow, search, backup, unsent, explicit off and resume.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
