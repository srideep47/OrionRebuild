package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*

/** Generated editor pixels, simulated clock, real media serialization and a byte-counting fake socket. */
internal fun Instrumentation.runLiveStaticScreenFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val frames = try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = 22f
                color = 0xffc4d2e1.toInt()
            }
            canvas.drawColor(0xff101824.toInt())
            for (line in 1..19) {
                canvas.drawText("  $line    val orbit$line = project.windows.filter { it.visible }", 30f, line * 34f, paint)
            }
            val first = checkNotNull(boundedLiveJpeg(bitmap))
            canvas.drawText("  20    save(orbit19)", 30f, 680f, paint)
            listOf(first, checkNotNull(boundedLiveJpeg(bitmap))).also { check(!it[0].contentEquals(it[1])) }
        } finally { bitmap.recycle() }
        runBlocking {
            withTimeout(10000) {
                val socket = FakeLiveSocket()
                val live = CompletableDeferred<Unit>()
                val call = GeminiDuplex(LiveKeyStore({ "fixture" }, {}).load(), {}, syntheticFocus, socket,
                    { live.complete(Unit); awaitCancellation() }) { _, _ -> }
                try {
                    call.start()
                    socket.created.await()
                    call.onMessage(socket, """{"setupComplete":{}}""")
                    live.await()
                    var time = 0L
                    val gate = LiveVisionGate { time }
                    gate.focus(true)
                    // A capture without a screen clock preserves the original send-every-frame path.
                    fun measure(capture: LiveVisionGate.Capture, changing: Boolean): Pair<Int, Long> {
                        val start = socket.sends.get()
                        var bytes = 0L
                        repeat(60) { tick ->
                            time = tick * 1000L
                            val jpeg = frames[if (changing) tick % 2 else 0]
                            socket.queued = 0L
                            call.frame(jpeg, capture)
                            bytes += socket.queued
                        }
                        return socket.sends.get() - start to bytes
                    }
                    val baseline = measure(LiveVisionGate.Capture(), false)
                    gate.select(Vision.Screen)
                    val reduced = measure(checkNotNull(gate.capture), false)
                    check(baseline.first == 60 && reduced.first == 12 && baseline.second == reduced.second * 5)
                    val changed = measure(LiveVisionGate.Capture(), true)
                    gate.select(Vision.Screen)
                    val capture = checkNotNull(gate.capture)
                    check(measure(capture, true) == changed && changed.first == 60)
                    socket.queued = 0L
                    call.frame(frames[1], capture)
                    check(socket.queued == 0L && capture.state == FrameState.Queued)
                    call.speech(call.captureToken(), byteArrayOf(0, 0), 2)
                    check(socket.queued > 0)
                    socket.queued = LiveUplink.VIDEO_BACKLOG
                    call.frame(frames[1], capture)
                    check(capture.state == FrameState.Throttled)
                    socket.queued = 0L
                    call.frame(frames[1], capture)
                    check(socket.queued > 0 && capture.state == FrameState.Queued)
                    gate.focus(false)
                    gate.focus(true)
                    socket.queued = 0L
                    call.frame(frames[0], capture)
                    check(socket.queued == 0L)
                    call.frame(frames[1], checkNotNull(gate.capture))
                    check(socket.queued > 0 && call.active)
                    report.putString("static", "60 samples, $baseline to $reduced (frames, JSON bytes)")
                    report.putString("changing", "Both $changed. Speech, recovery and refocus passed.")
                } finally { call.end() }
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
