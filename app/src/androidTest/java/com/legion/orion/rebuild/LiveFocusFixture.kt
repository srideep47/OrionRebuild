package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.ui.shell.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** No AudioManager, receiver registration, provider call, microphone or camera. */
internal fun Instrumentation.runLiveFocusFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val setup = """{"setupComplete":{}}"""
        val text = """{"serverContent":{"inputTranscription":{"text":"partial orbit"}}}"""
        runBlocking {
            withTimeout(20000) {
                for (mode in 0..8) {
                    val socket = FakeLiveSocket()
                    val key = LiveKeyStore({ "fixture" }, {}).load()
                    val entered = CompletableDeferred<LiveFocusEvents>()
                    val release = CountDownLatch(1)
                    val active = CompletableDeferred<Unit>()
                    val removed = CompletableDeferred<Unit>()
                    val finished = CompletableDeferred<String>()
                    val starts = AtomicInteger()
                    val grants = AtomicInteger()
                    val abandoned = AtomicInteger()
                    val releases = AtomicInteger()
                    val stopped = AtomicInteger()
                    val ends = AtomicInteger()
                    val input = LiveInput()
                    val focus = LiveAudioFocus { interrupt ->
                        val events = LiveFocusEvents(interrupt)
                        events.acquire({}, { releases.incrementAndGet(); removed.complete(Unit) }, {
                            entered.complete(events)
                            check(release.await(4, TimeUnit.SECONDS))
                            if (mode == 0) false else {
                                grants.incrementAndGet()
                                if (mode == 1) events.noisy()
                                true
                            }
                        }, { abandoned.incrementAndGet() })
                    }
                    val call = GeminiDuplex(key, { input.capture(it)?.invoke() }, focus, socket, {
                        starts.incrementAndGet()
                        active.complete(Unit)
                        try { awaitCancellation() } finally { stopped.incrementAndGet() }
                    }) { reason, ended -> if (ended) { ends.incrementAndGet(); finished.complete(reason) } }
                    try {
                        call.start()
                        socket.created.await()
                        call.onMessage(socket, setup)
                        val events = entered.await()
                        call.onMessage(socket, setup)
                        check(!call.mediaReady.value && starts.get() == 0)
                        if (mode == 2) call.end()
                        release.countDown()
                        if (mode >= 3) {
                            active.await()
                            check(call.mediaReady.value)
                            call.onMessage(socket, text)
                            check(input.draft.text == "partial orbit")
                            when (mode) {
                                3 -> events.focus(AudioManager.AUDIOFOCUS_LOSS)
                                4 -> events.focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                                5 -> events.focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
                                6 -> events.noisy()
                                7 -> call.end()
                                8 -> call.onFailure(socket, java.io.IOException(), null)
                            }
                        }
                        val reason = finished.await()
                        removed.await()
                        if (mode != 2 && mode != 7) {
                            check(reason.contains("discarded") && !call.speechIntact)
                            check(input.finish(call.speechIntact) == null)
                        }
                        events.focus(AudioManager.AUDIOFOCUS_GAIN)
                        events.noisy()
                        call.onMessage(socket, setup)
                        call.end()
                        check(!call.active && !call.mediaReady.value && ends.get() == 1)
                        check(grants.get() == if (mode == 0) 0 else 1)
                        check(abandoned.get() == grants.get() && releases.get() == 1)
                        check(starts.get() == if (mode < 3) 0 else 1)
                        check(stopped.get() == starts.get() && socket.canceled.get() == 1)
                    } finally {
                        release.countDown()
                        call.end()
                    }
                }
            }
        }
        report.putString("step", "Nine focus cases. No premature capture or gain restart. Each grant released once.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
