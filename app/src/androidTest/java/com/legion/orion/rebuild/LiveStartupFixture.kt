package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.ui.shell.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** Exercise callbacks inside newWebSocket without opening a socket, microphone or camera. */
internal fun Instrumentation.runLiveStartupFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val setup = """{"setupComplete":{}}"""
        val text = """{"serverContent":{"inputTranscription":{"text":"orbit"}}}"""
        runBlocking {
            withTimeout(15000) {
                for (mode in 0..5) {
                    val key = LiveKeyStore({ "synthetic" }, {}).load()
                    val socket = FakeLiveSocket()
                    val entered = CompletableDeferred<Unit>()
                    val release = CountDownLatch(1)
                    val starts = AtomicInteger()
                    val creates = AtomicInteger()
                    val ends = AtomicInteger()
                    val activated = CompletableDeferred<Unit>()
                    val input = LiveInput()
                    val factory = object : WebSocket.Factory {
                        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
                            creates.incrementAndGet()
                            socket.newWebSocket(request, listener)
                            listener.onMessage(socket, setup)
                            listener.onMessage(socket, setup)
                            if (mode == 1) listener.onFailure(socket, java.io.IOException(), null)
                            entered.complete(Unit)
                            check(release.await(4, TimeUnit.SECONDS))
                            return socket
                        }
                    }
                    val capture = LiveVisionGate.Capture()
                    val call = GeminiDuplex(key, { input.capture(it)?.invoke() }, syntheticFocus, factory, {
                        starts.incrementAndGet()
                        activated.complete(Unit)
                        awaitCancellation()
                    }) { _, ended -> if (ended) ends.incrementAndGet() }
                    try {
                        call.start()
                        call.start()
                        entered.await()
                        delay(40)
                        check(!call.mediaReady.value && !call.canCapture(capture) && starts.get() == 0)
                        if (mode == 2) call.end()
                        release.countDown()
                        check(key.start {}) // factory returned, including late-socket cleanup
                        if (mode == 1 || mode == 2) {
                            check(!call.active && starts.get() == 0)
                        } else {
                            activated.await()
                            check(call.mediaReady.value && call.canCapture(capture))
                            call.onMessage(socket, setup)
                            call.onMessage(socket, text)
                            check(input.draft.text == "orbit")
                            when (mode) {
                                0 -> call.end()
                                3 -> call.onMessage(socket, """{"serverContent":{"inputTranscription":{"text":42}}}""")
                                4 -> call.onMessage(socket, ByteString.of(*ByteArray(LiveWire.MAX_MESSAGE_SIZE + 1)))
                                5 -> {
                                    val malformed = text.toByteArray()
                                    malformed[text.indexOf("orbit")] = 0xff.toByte()
                                    call.onMessage(socket, ByteString.of(*malformed))
                                }
                            }
                            check(starts.get() == 1)
                            check((input.finish(call.speechIntact) != null) == (mode == 0))
                        }
                        call.onMessage(socket, text)
                        call.onMessage(socket, setup)
                        call.end()
                        check(!call.mediaReady.value && !call.canCapture(capture) && input.draft.text.isEmpty())
                        check(creates.get() == 1 && ends.get() == 1 && socket.canceled.get() == 1)
                    } finally {
                        release.countDown()
                        call.end()
                    }
                }
            }
        }
        report.putString("step", "Six startup and speech cases. One close per socket, no early audio or capture.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
