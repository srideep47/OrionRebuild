package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.ui.shell.*
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal val syntheticFocus = LiveAudioFocus { AutoCloseable {} }

internal class FakeLiveSocket : WebSocket, WebSocket.Factory {
    val created = CompletableDeferred<Unit>()
    val canceled = AtomicInteger()
    val sends = AtomicInteger()
    private lateinit var original: Request
    override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
        original = request
        created.complete(Unit)
        return this
    }
    override fun request() = original
    var queued = 0L
    var reject = false
    override fun queueSize() = queued
    override fun send(text: String): Boolean {
        if (reject) return false
        queued += text.toByteArray().size
        sends.incrementAndGet()
        return true
    }
    override fun send(bytes: ByteString): Boolean = error("Unexpected binary message")
    override fun close(code: Int, reason: String?) = true
    override fun cancel() { canceled.incrementAndGet() }
}

/** The injected socket never connects. Audio is a cancellable coroutine without hardware. */
internal fun Instrumentation.runLiveRevokeFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        runBlocking {
            withTimeout(20_000) {
                var value = "fixture-A"
                var fail = false
                val store = LiveKeyStore({ value }, { value = it; check(!fail) })
                val firstKey = store.load()
                val firstSocket = FakeLiveSocket()
                val ends = AtomicInteger()
                val first = GeminiDuplex(firstKey, { error("Late speech") }, syntheticFocus, firstSocket,
                    { error("Late setup") }) { _, ended -> if (ended) ends.incrementAndGet() }
                first.start()
                firstSocket.created.await()
                val secondKey = checkNotNull(store.update(firstKey, "fixture-B"))
                check(firstSocket.canceled.get() == 1 && ends.get() == 1)
                val secondSocket = FakeLiveSocket()
                val started = CompletableDeferred<Unit>()
                val released = CompletableDeferred<Unit>()
                val origin = DraftDestination("Claude", "orbit", "", "")
                val stream = LiveInput(origin) { secondKey.canStart }
                val second = GeminiDuplex(secondKey, { stream.capture(it)?.invoke() }, syntheticFocus, secondSocket, {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { released.complete(Unit) }
                }) { _, ended -> if (ended) ends.incrementAndGet() }
                second.start()
                secondSocket.created.await()
                val setup = """{"setupComplete":{}}"""
                first.onMessage(firstSocket, setup)
                first.onClosing(firstSocket, 1000, "late")
                check(second.active && ends.get() == 1)
                second.onMessage(secondSocket, setup)
                started.await()
                val text = """{"serverContent":{"inputTranscription":{"text":"review orbit"}}}"""
                second.onMessage(secondSocket, text)
                val queued = checkNotNull(stream.capture(" late"))
                val capture = LiveVisionGate.Capture()
                second.frame(byteArrayOf(1, 2), capture)
                check(secondSocket.sends.get() == 1)
                fail = true
                val failed = checkNotNull(store.update(secondKey, ""))
                check(!failed.canStart && !second.active)
                released.await()
                queued()
                second.onMessage(secondSocket, text)
                second.frame(byteArrayOf(3), capture)
                second.end()
                check(secondSocket.sends.get() == 1 && secondSocket.canceled.get() == 1 && ends.get() == 2)
                val draft = checkNotNull(stream.finish(true))
                check(draft.text == "review orbit" && draft.origin == origin)
                fail = false
                val lastKey = checkNotNull(store.update(failed, "fixture-C"))
                val lastSocket = FakeLiveSocket()
                val last = GeminiDuplex(lastKey, {}, syntheticFocus, lastSocket, { error("No setup") }) { _, ended ->
                    if (ended) ends.incrementAndGet()
                }
                last.start()
                lastSocket.created.await()
                checkNotNull(store.update(lastKey, ""))
                check(lastSocket.canceled.get() == 1 && ends.get() == 3)
                report.putString("step", "Three synthetic sessions stopped once each. Audio released, late frames and speech dropped, original draft retained.")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Exercise playback backpressure and new-session recovery without a network or audio device. */
internal fun Instrumentation.runLivePlaybackFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        runBlocking {
            withTimeout(20_000) {
                val key = LiveKeyStore({ "fixture" }, {}).load()
                val packet = ByteArray(24_000) { it.toByte() }
                val data = java.util.Base64.getEncoder().encodeToString(packet)
                val message = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"$data"}}]}}}"""
                val interrupt = """{"serverContent":{"interrupted":true}}"""
                for (step in 0..2) {
                    val socket = FakeLiveSocket()
                    val status = CompletableDeferred<String>()
                    val session = GeminiDuplex(key, {}, syntheticFocus, socket, { awaitCancellation() }) { text, ended ->
                        if (ended) status.complete(text)
                    }
                    session.start()
                    try {
                        socket.created.await()
                        session.onMessage(socket, """{"setupComplete":{}}""")
                        session.mediaReady.first { it }
                        repeat(MAX_LIVE_PCM_BYTES / packet.size) { session.onMessage(socket, message) }
                        check(session.active)
                        session.onMessage(socket, interrupt)
                        repeat(MAX_LIVE_PCM_BYTES / packet.size) { session.onMessage(socket, message) }
                        check(session.active)
                        when (step) {
                            0 -> session.onMessage(socket, message)
                            1 -> session.onMessage(socket, ByteString.of(*ByteArray(LiveWire.MAX_MESSAGE_SIZE + 1)))
                            else -> session.end()
                        }
                        check(status.await() == if (step == 2) "Call ended" else "Playback overloaded. Incomplete speech discarded.")
                        check(session.speechIntact == (step == 2))
                        check(socket.canceled.get() == 1)
                    } finally { session.end() }
                }
                val queue = LivePlayback()
                repeat(8) { check(queue.offer(packet)) }
                var bytes = 0
                val player = launch(start = CoroutineStart.UNDISPATCHED) {
                    queue.drain({ error("Unexpected flush") }) { block, offset, count ->
                        val part = minOf(318, count)
                        repeat(part) { check(block[offset + it] == (bytes + it).rem(packet.size).toByte()) }
                        bytes += part
                        part
                    }
                }
                check(bytes == MAX_LIVE_PCM_BYTES && queue.retainedBytes == 0)
                player.cancelAndJoin()
                report.putString("step", "Exact partial-write drain of $bytes bytes, interrupts reclaimed capacity, both overloads stopped once, fresh session healthy.")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** In-memory JPEG, PCM and simulated network congestion. Never touches media devices. */
internal fun Instrumentation.runLiveUplinkFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val random = java.util.Random(147)
        val pixels = IntArray(1280 * 720) { random.nextInt() or (0xff shl 24) }
        val image = android.graphics.Bitmap.createBitmap(pixels, 1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
        val raw = java.io.ByteArrayOutputStream()
        check(image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, raw))
        val frame = checkNotNull(boundedLiveJpeg(image))
        check(!image.isRecycled)
        image.recycle()
        val camera = checkNotNull(boundedCameraJpeg(raw.toByteArray()))
        check(raw.size() > LiveUplink.JPEG_LIMIT && camera.size <= LiveUplink.JPEG_LIMIT)
        check(boundedCameraJpeg(camera) === camera && frame.size <= LiveUplink.JPEG_LIMIT)
        // Inject a synthetic EXIF orientation of 6 (90 degrees) into the landscape JPEG.
        val exif = "ffe1002245786966000049492a0008000000010012010300010000000600000000000000"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val original = raw.toByteArray()
        val portrait = checkNotNull(boundedCameraJpeg(original.copyOfRange(0, 2) + exif +
            original.copyOfRange(2, original.size)))
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(portrait, 0, portrait.size, bounds)
        check(bounds.outHeight > bounds.outWidth && bounds.outWidth > 0)
        report.putString("jpeg", "Original " + raw.size() + ", camera " + camera.size + ", screen " + frame.size)
        runBlocking {
            withTimeout(20_000) {
                val key = LiveKeyStore({ "fixture" }, {}).load()
                for (mode in 0..2) {
                    val socket = FakeLiveSocket()
                    val input = LiveInput()
                    val status = CompletableDeferred<String>()
                    val session = GeminiDuplex(key, {}, syntheticFocus, socket, { awaitCancellation() }) { reason, ended ->
                        if (ended) status.complete(reason)
                    }
                    session.start()
                    try {
                        socket.created.await()
                        check(key.start {}) // Wait for socket publication.
                        session.onMessage(socket, """{"setupComplete":{}}""")
                        session.mediaReady.first { it }
                        val capture = LiveVisionGate.Capture()
                        session.frame(frame, capture)
                        check(socket.sends.get() == 1 && socket.queued <= LiveUplink.VIDEO_LIMIT)
                        check(capture.state == FrameState.Queued)
                        socket.queued = LiveUplink.VIDEO_BACKLOG
                        var attempted = 0
                        repeat(10) { if (session.canCapture(capture)) attempted++ }
                        check(attempted == 0 && capture.state == FrameState.Throttled)
                        socket.queued = 31_999
                        session.frame(ByteArray(LiveUplink.JPEG_LIMIT), capture)
                        check(socket.sends.get() == 1)
                        check(capture.state == FrameState.Throttled)
                        socket.queued = 0
                        check(session.canCapture(capture))
                        session.frame(camera, capture)
                        check(capture.state == FrameState.Queued && socket.sends.get() == 2)
                        socket.queued = 0
                        capture.revoke()
                        session.frame(camera, capture)
                        check(socket.sends.get() == 2 && capture.state == FrameState.Paused)
                        val samples = ByteArray(1280)
                        val stale = session.captureToken()
                        session.mute(true)
                        session.mute(false)
                        session.speech(stale, samples, samples.size)
                        check(socket.sends.get() == 2)
                        val token = session.captureToken()
                        socket.queued = LiveUplink.VIDEO_LIMIT
                        session.speech(token, samples, samples.size)
                        check(socket.sends.get() == 3 && socket.queued <= LiveUplink.LIMIT)
                        val late = checkNotNull(input.capture(" late"))
                        input.capture("partial")!!()
                        when (mode) {
                            0 -> {
                                socket.queued = LiveUplink.LIMIT - 1
                                session.speech(token, samples, samples.size)
                            }
                            1 -> {
                                socket.reject = true
                                session.speech(token, samples, samples.size)
                            }
                            else -> session.onFailure(socket, java.io.IOException(), null)
                        }
                        check(status.await().contains("discarded") && !session.speechIntact)
                        check(input.finish(session.speechIntact) == null)
                        late()
                        check(input.draft.text.isEmpty() && socket.canceled.get() == 1)
                    } finally { session.end() }
                }
                report.putString("step", "Video skipped, audio reserved, stale captures blocked. Congestion, send rejection and disconnect discarded partial speech.")
            }
        }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
