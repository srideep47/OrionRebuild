package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*

/** Synthetic frames, actual Handler deadlines, no camera or microphone. */
internal fun Instrumentation.runLiveCameraCycleFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        runBlocking {
            withTimeout(20000) {
                val socket = FakeLiveSocket()
                val live = CompletableDeferred<Unit>()
                val call = GeminiDuplex(LiveKeyStore({ "fixture" }, {}).load(), {}, syntheticFocus, socket,
                    { live.complete(Unit); awaitCancellation() }) { _, _ -> }
                try {
                    call.start()
                    socket.created.await()
                    call.onMessage(socket, """{"setupComplete":{}}""")
                    live.await()
                    val handler = Handler(Looper.getMainLooper())
                    val stopped = CompletableDeferred<String>()
                    val gate = LiveVisionGate()
                    fun cycle() = LiveCameraCycle(
                        { timer, delay -> handler.postDelayed(timer, delay) },
                        { handler.removeCallbacks(it) },
                    ) { reason ->
                        if (reason != null) {
                            gate.select(Vision.Off)
                            stopped.complete(reason)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        gate.focus(true)
                        gate.select(Vision.Front)
                        val first = checkNotNull(gate.capture)
                        val old = cycle()
                        check(old.start() && old.opened() && old.configured())
                        val stale = checkNotNull(old.request())
                        old.close()
                        gate.select(Vision.Rear)
                        stale.run()
                        check(!old.received())
                        call.frame(byteArrayOf(1), first)
                        check(!stopped.isCompleted && socket.sends.get() == 0)
                        val current = cycle()
                        val rear = checkNotNull(gate.capture)
                        check(current.start() && current.opened() && current.configured())
                        val firstFrame = checkNotNull(current.request())
                        check(current.received())
                        call.frame(byteArrayOf(2), rear)
                        check(socket.sends.get() == 1 && rear.state == FrameState.Queued)
                        checkNotNull(current.request())
                        current.fail("stale failure", firstFrame)
                        repeat(100) { check(current.request() == null) }
                        check(stopped.await() == "Camera stopped delivering frames")
                        check(gate.source == Vision.Off && !current.received())
                        call.frame(byteArrayOf(3), rear)
                        check(call.active && socket.sends.get() == 1)
                        call.speech(call.captureToken(), byteArrayOf(0, 0), 2)
                        check(socket.sends.get() == 2 && call.active)
                    }
                } finally { call.end() }
                check(socket.canceled.get() == 1)
            }
        }
        report.putString("step", "100 duplicate requests blocked, stale callbacks ignored, timeout stopped only video, synthetic speech continued.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
