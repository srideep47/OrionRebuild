package com.legion.orion.rebuild.ui

import org.junit.Assert.*
import org.junit.Test

class DictationTest {
    private class Fake {
        var stops = 0
        val releases = mutableListOf<Boolean>()
        val completions = mutableListOf<Pair<String?, String?>>()
        var stopFailure = false
        var callbackOnRelease = false

        val session: Dictation = Dictation({
            stops++
            check(!stopFailure)
        }, { cancelled ->
            releases.add(cancelled)
            if (callbackOnRelease) lateCallback()
        }) { words, error -> completions.add(words to error) }

        fun lateCallback() = session.result("late transcript")
    }

    @Test fun finishingBlocksRestartsUntilExactlyOneFinalResult() {
        val fake = Fake()
        with(fake.session) {
            ready()
            partial("half")
            finish(true)
            finish(false)
            finish(true)
            ready()
            partial("ignore")
            timeout(Dictation.Phase.Listening)
            assertEquals(Dictation.Phase.Finishing, phase)
            assertEquals("Finishing…", status)
            assertTrue(fake.completions.isEmpty())
            result("  complete  ")
            result("duplicate")
            fail("late")
        }
        assertEquals(1, fake.stops)
        assertEquals(listOf(false), fake.releases)
        assertEquals(listOf("complete" to null), fake.completions)
    }

    @Test fun disposalIgnoresReentrantAndLateCallbacks() {
        val fake = Fake()
        fake.callbackOnRelease = true
        with(fake.session) {
            cancel()
            ready()
            partial("stale")
            result("stale")
            cancel()
            assertEquals(Dictation.Phase.Closed, phase)
        }
        assertEquals(listOf(true), fake.releases)
        assertEquals(listOf(null to null), fake.completions)
    }

    @Test fun naturalEndDoesNotAskRecognizerToStopTwice() {
        val fake = Fake()
        fake.session.finish(false)
        fake.session.finish(true)
        fake.session.result(" ")
        assertEquals(0, fake.stops)
        assertNotNull(fake.completions.single().second)
        assertNull(fake.completions.single().first)
    }

    @Test fun missingCallbacksTimeOutWithoutCommittingPartialText() {
        val startup = Fake()
        startup.session.timeout(Dictation.Phase.Starting)
        startup.lateCallback()
        assertTrue(startup.completions.single().second!!.contains("timed out"))
        val fake = Fake()
        with(fake.session) {
            partial("part")
            timeout(Dictation.Phase.Starting)
            assertEquals(Dictation.Phase.Listening, phase)
            timeout(Dictation.Phase.Listening)
            assertEquals(1, fake.stops)
            timeout(Dictation.Phase.Finishing)
        }
        fake.lateCallback()
        assertNull(fake.completions.single().first)
        assertEquals(listOf(true), fake.releases)
    }

    @Test fun stopExceptionAlwaysReleasesTheMicrophone() {
        val fake = Fake()
        fake.stopFailure = true
        fake.session.finish(true)
        assertEquals(listOf(true), fake.releases)
        assertNotNull(fake.completions.single().second)
    }
}
