package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Pure display fixture. No media, credentials, network or system permissions. */
internal fun Instrumentation.runLiveIndicatorFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val ended = CountDownLatch(1)
        val gate = LiveVisionGate()
        var phase by mutableIntStateOf(0)
        var stopped = false
        runOnMainSync {
            gate.focus(true)
            gate.select(Vision.Screen)
            val old = checkNotNull(gate.capture)
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    Surface {
                        Column(Modifier.safeDrawingPadding().wrapContentWidth(androidx.compose.ui.Alignment.Start).width(320.dp)) {
                            LiveCallPanel(host, "Live", gate.source, false, LiveDraft(),
                                toggleMute = {}, select = {
                                    if (it == Vision.Off) stopped = true
                                    gate.select(it)
                                }, clear = {}, end = { ended.countDown() },
                                frame = gate.capture?.state ?: FrameState.Paused)
                            host.liveControls.current?.let {
                                LiveSheetBar(it, remember { FocusRequester() }, compact = true)
                            }
                            Button(onClick = {
                                when (phase++) {
                                    0 -> old.report(FrameState.Queued)
                                    1 -> old.report(FrameState.Throttled)
                                    2 -> gate.focus(false)
                                    3 -> {
                                        gate.select(Vision.Rear)
                                        gate.focus(true)
                                        old.report(FrameState.Queued)
                                        check(gate.capture?.state == FrameState.Waiting)
                                    }
                                    4 -> gate.capture?.report(FrameState.Queued)
                                }
                            }) { Text("Next sample") }
                        }
                    }
                }
            }
        }
        check(ended.await(180, TimeUnit.SECONDS))
        check(stopped && phase == 5 && gate.source == Vision.Off)
        report.putString("step", "Compact panel and sheet, five changes, stale report ignored, sharing stopped and call ended.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
