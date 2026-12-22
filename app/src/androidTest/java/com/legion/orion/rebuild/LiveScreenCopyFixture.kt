package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.PixelCopy
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*

/** Fake callbacks on generated solid-color bitmaps. Never requests a real window copy. */
internal fun Instrumentation.runLiveScreenCopyFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        runBlocking {
            withTimeout(15000) {
                val socket = FakeLiveSocket()
                val live = CompletableDeferred<Unit>()
                val call = GeminiDuplex(LiveKeyStore({ "fixture" }, {}).load(), {}, syntheticFocus, socket,
                    { live.complete(Unit); awaitCancellation() }) { _, _ -> }
                try {
                    call.start()
                    socket.created.await()
                    call.onMessage(socket, """{"setupComplete":{}}""")
                    live.await()
                    withContext(Dispatchers.Main) {
                        val gate = LiveVisionGate()
                        gate.focus(true)
                        fun next(): LiveVisionGate.Capture {
                            gate.select(Vision.Screen)
                            return checkNotNull(gate.capture)
                        }
                        var visible = true
                        var size = 2560 to 1440
                        suspend fun run(capture: LiveVisionGate.Capture, copy: (Bitmap, (Int) -> Unit) -> Unit) =
                            shareScreenFrames(capture, { call.canCapture(capture) }, { call.frame(it, capture) },
                                { size }, { visible }, copy, timeoutMs = 200, intervalMs = 10)
                        val pending = mutableListOf<Pair<Bitmap, (Int) -> Unit>>()
                        val first = next()
                        val job = launch(start = CoroutineStart.UNDISPATCHED) {
                            run(first) { bitmap, done -> pending.add(bitmap to done) }
                        }
                        gate.focus(false)
                        job.cancelAndJoin()
                        check(pending.size == 1 && !pending[0].first.isRecycled)
                        gate.focus(true)
                        val timeout = runCatching {
                            run(next()) { bitmap, done -> pending.add(bitmap to done) }
                        }.exceptionOrNull()
                        check(timeout is ScreenCopyFailure && pending.size == 2)
                        check(runCatching { run(next()) { _, _ -> error("Extra copy") } }
                            .exceptionOrNull() is ScreenCopyFailure)
                        pending.forEach { (bitmap, done) ->
                            check(!bitmap.isRecycled && bitmap.width == 1280)
                            bitmap.eraseColor(0xff553322.toInt())
                            done(PixelCopy.SUCCESS)
                            done(PixelCopy.SUCCESS)
                            check(bitmap.isRecycled)
                        }
                        check(socket.sends.get() == 0)
                        var attempts = 0
                        val failed = runCatching {
                            run(next()) { _, done -> attempts++; done(PixelCopy.ERROR_SOURCE_NO_DATA) }
                        }.exceptionOrNull()
                        check(failed is ScreenCopyFailure && attempts == 3)
                        val secure = next()
                        val paused = launch(start = CoroutineStart.UNDISPATCHED) {
                            run(secure) { _, done -> visible = false; done(PixelCopy.SUCCESS) }
                        }
                        check(secure.state == FrameState.Paused && socket.sends.get() == 0)
                        paused.cancelAndJoin()
                        visible = true
                        val good = next()
                        var prior: Bitmap? = null
                        val resumed = launch {
                            run(good) { bitmap, done ->
                                if (prior == null) {
                                    prior = bitmap
                                    size = 200 to 100
                                } else {
                                    check(prior?.isRecycled == true && bitmap.width == 200)
                                    bitmap.eraseColor(0xff225533.toInt())
                                }
                                done(PixelCopy.SUCCESS)
                            }
                        }
                        while (socket.sends.get() == 0) delay(1)
                        resumed.cancelAndJoin()
                        check(socket.sends.get() == 1 && good.state == FrameState.Queued)
                        gate.select(Vision.Off)
                        call.speech(call.captureToken(), byteArrayOf(0, 0), 2)
                        check(socket.sends.get() == 2 && call.active)
                    }
                } finally { call.end() }
            }
        }
        report.putString("step", "Late writes retired safely, third copy blocked, three failures bounded, protected and resized frames dropped, sharing and speech recovered.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(650)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
