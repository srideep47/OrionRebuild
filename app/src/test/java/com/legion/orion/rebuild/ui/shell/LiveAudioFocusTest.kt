package com.legion.orion.rebuild.ui.shell

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

class LiveAudioFocusTest {
    @Test fun lossAndNoisyAreTerminalEvenAfterGain() {
        for (change in listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, null)) {
            val messages = mutableListOf<String>()
            val events = LiveFocusEvents { messages.add(it) }
            events.focus(AudioManager.AUDIOFOCUS_GAIN)
            assertTrue(messages.isEmpty())
            if (change == null) events.noisy() else events.focus(change)
            events.focus(AudioManager.AUDIOFOCUS_GAIN)
            events.noisy()
            events.focus(AudioManager.AUDIOFOCUS_LOSS)
            assertEquals(1, messages.size)
        }
    }

    @Test fun releaseOnceAndIgnoreLateCallbacks() {
        val order = mutableListOf<String>()
        val events = LiveFocusEvents { error("Late interruption") }
        val lease = checkNotNull(events.acquire({ order.add("register") }, { order.add("unregister") },
            { order.add("request"); true }, { order.add("abandon"); events.noisy() }))
        lease.close()
        lease.close()
        events.focus(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf("register", "request", "abandon", "unregister"), order)
    }

    @Test fun refusalAndExceptionUnsubscribeWithoutAbandoning() {
        for (failure in listOf(false, true)) {
            var removed = 0
            val events = LiveFocusEvents { error("Expired") }
            val result = runCatching {
                events.acquire({}, { removed++ }, { if (failure) error("Unavailable") else false }, { error("Denied") })
            }
            assertEquals(failure, result.isFailure)
            assertNull(result.getOrNull())
            assertEquals(1, removed)
            events.noisy()
        }
    }

    @Test fun interruptionDuringRegistrationSkipsRequest() {
        var interrupted = 0
        val events = LiveFocusEvents { interrupted++ }
        var removed = false
        assertNull(events.acquire({ events.noisy() }, { removed = true }, { error("Stale request") }, {}))
        assertEquals(1, interrupted)
        assertTrue(removed)
    }

    @Test fun abandonFailureStillUnregisters() {
        var removed = 0
        val events = LiveFocusEvents {}
        val lease = checkNotNull(events.acquire({}, { removed++ }, { true }, { error("Unavailable") }))
        assertTrue(runCatching { lease.close() }.isFailure)
        lease.close()
        assertEquals(1, removed)
    }
}
