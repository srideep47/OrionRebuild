package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.*
import org.junit.Test

class ResultSpeechTest {
    private class Fake : ResultSpeaker {
        lateinit var start: () -> Unit
        lateinit var end: (String?) -> Unit
        var request = ""
        var releases = 0
        var throwOnPlay = false
        override fun play(text: String, started: () -> Unit, finished: (String?) -> Unit) {
            start = started
            end = finished
            request = text
            check(!throwOnPlay)
        }
        override fun release() {
            releases++
            end("reentrant error")
        }
    }

    @Test fun narrationAndCaptureExcludeEachOtherEvenWhileStarting() {
        val slot = LiveControlSlot()
        val engines = mutableListOf<Fake>()
        val speech = ResultSpeech(slot) { Fake().also(engines::add) }
        val unregister = slot.registerInput { true }
        speech.read("During dictation")
        assertTrue(engines.isEmpty())
        unregister()
        assertTrue(slot.reserveCall())
        speech.read("While connecting")
        assertTrue(engines.isEmpty())
        slot.releaseCall()
        speech.read("Counts")
        assertFalse(slot.reserveCall())
        val other = ResultSpeech(slot) { Fake().also(engines::add) }
        other.read("Reply")
        assertNotNull(other.error)
        engines.single().start()
        assertTrue(slot.busy())
        engines.single().end(null)
        assertFalse(slot.busy())
        other.read("Reply")
        assertTrue(other.active)
        other.stop()
        assertTrue(slot.reserveCall())
    }

    @Test fun brokenOutputCannotHoldTheVoiceSlot() {
        val slot = LiveControlSlot()
        val speech = ResultSpeech(slot) { Fake().apply { throwOnPlay = true } }
        speech.read("Counts")
        assertFalse(slot.busy())
        assertNotNull(speech.error)
    }

    @Test fun lazyAndInterruptibleDuringStartup() {
        val engines = mutableListOf<Fake>()
        val speech = ResultSpeech { Fake().also(engines::add) }
        speech.read("  ")
        assertTrue(engines.isEmpty())
        speech.read("Test status")
        val first = engines.single()
        assertEquals("Test status", first.request)
        speech.stop()
        first.start()
        first.end("late error")
        assertFalse(speech.active)
        assertFalse(speech.speaking)
        assertNull(speech.error)
        assertEquals(1, first.releases)
    }

    @Test fun staleCompletionAndTimeoutCannotStopNextResult() {
        val engines = mutableListOf<Fake>()
        val speech = ResultSpeech { Fake().also(engines::add) }
        speech.read("first")
        val first = engines.single()
        first.start()
        assertTrue(speech.speaking)
        speech.read("next")
        assertEquals(1, first.releases)
        first.end("late failure")
        first.start()
        speech.timeout(first, false)
        assertTrue(speech.active)
        assertFalse(speech.speaking)
        val second = engines.last()
        second.start()
        speech.timeout(second, false)
        assertTrue(speech.speaking)
        second.end(null)
        speech.stop()
        assertNull(speech.error)
        assertEquals(1, second.releases)
    }

    @Test fun longRepliesResetTimeoutWithoutRecreatingTheSpeaker() {
        val speaker = Fake()
        val speech = ResultSpeech { speaker }
        speech.read("long reply")
        speaker.start()
        val first = speech.segment
        speaker.start()
        speech.timeout(speaker, true, first)
        assertTrue(speech.active)
        speech.timeout(speaker, true, speech.segment)
        assertFalse(speech.active)
        assertEquals(1, speaker.releases)
    }

    @Test fun interruptedMidSentenceDoesNotRestart() {
        val engine = Fake()
        val speech = ResultSpeech { engine }
        speech.read("hello")
        engine.start()
        speech.stop()
        engine.start()
        engine.end(null)
        assertFalse(speech.speaking)
        assertFalse(speech.active)
        assertEquals(1, engine.releases)
    }

    @Test fun stalledEngineAndPlaybackReleaseResources() {
        for (playing in listOf(false, true)) {
            val engine = Fake()
            val speech = ResultSpeech { engine }
            speech.read("test")
            if (playing) engine.start()
            speech.timeout(engine, playing)
            assertFalse(speech.active)
            assertNotNull(speech.error)
            assertEquals(1, engine.releases)
        }
    }

    @Test fun failuresKeepErrorWithoutLeavingAnActiveSpeaker() {
        val broken = Fake().apply { throwOnPlay = true }
        val speech = ResultSpeech { broken }
        speech.read("test")
        assertFalse(speech.active)
        assertNotNull(speech.error)
        assertEquals(1, broken.releases)
        val missing = ResultSpeech { error("no engine") }
        missing.read("test")
        assertFalse(missing.active)
        assertNotNull(missing.error)
    }

    @Test fun deniedOrBrokenFocusNeverStartsPlayback() {
        for (throws in listOf(false, true)) {
            val slot = LiveControlSlot()
            val fake = Fake()
            val speech = ResultSpeech(slot, LiveAudioFocus { if (throws) error("Unavailable") else null }) { fake }
            speech.read("Private reply")
            assertFalse(slot.busy())
            assertFalse(speech.active)
            assertEquals("", fake.request)
            assertEquals(1, fake.releases)
            assertTrue(speech.error!!.contains("focus"))
        }
    }

    @Test fun disconnectDuringGrantClosesLateLease() {
        var closed = 0
        val fake = Fake()
        val speech = ResultSpeech(focus = LiveAudioFocus { interrupt ->
            interrupt("Output disconnected")
            AutoCloseable { closed++ }
        }) { fake }
        speech.read("Private reply")
        assertFalse(speech.active)
        assertEquals("", fake.request)
        assertEquals(1, fake.releases)
        assertEquals(1, closed)
        assertTrue(speech.error!!.contains("disconnected"))
    }

    @Test fun interruptionsBeforeAndAfterStartupInvalidateEveryCallback() {
        val engines = mutableListOf<Fake>()
        val interrupts = mutableListOf<(String) -> Unit>()
        var closed = 0
        val speech = ResultSpeech(focus = LiveAudioFocus {
            interrupts.add(it)
            AutoCloseable { closed++ }
        }) { Fake().also(engines::add) }
        speech.read("First")
        interrupts.first()("Disconnected")
        engines.first().start()
        assertFalse(speech.active)
        assertFalse(speech.speaking)
        speech.read("Second")
        engines.last().start()
        interrupts.first()("Old interruption")
        assertTrue(speech.speaking)
        interrupts.last()("Loss")
        engines.last().end(null)
        assertFalse(speech.active)
        assertEquals("Loss. Reading stopped.", speech.error)
        assertEquals(listOf(1, 1), engines.map { it.releases })
        assertEquals(2, closed)
    }

    @Test fun normalFailureStopAndTimeoutReleaseFocusOnce() {
        for (exit in listOf("done", "error", "stop", "timeout", "throw")) {
            val fake = Fake().apply { throwOnPlay = exit == "throw" }
            var closed = 0
            val speech = ResultSpeech(focus = LiveAudioFocus {
                AutoCloseable { closed++; error("abandon failed") }
            }) { fake }
            speech.read("Reply")
            when (exit) {
                "done" -> fake.end(null)
                "error" -> fake.end("Failure")
                "stop" -> speech.stop()
                "timeout" -> speech.timeout(fake, false)
            }
            speech.stop()
            assertEquals(1, closed)
            assertEquals(1, fake.releases)
        }
    }
}
