package com.legion.orion.rebuild.ui.theme

import org.junit.Assert.*
import org.junit.Test

class KeypadSubmitTest {
    @Test fun aReleaseAfterFocusLossCannotSubmitTheNextField() {
        val enter = KeypadSubmit()
        assertTrue(enter.down(0, false))
        enter.reset()
        assertFalse(enter.down(1, false))
        assertFalse(enter.up(false, false) { fail() })
    }

    @Test fun imeConfirmationOnDownWaitsForReleaseAndOnlyRunsOnce() {
        val key = KeypadSubmit()
        assertFalse(key.deferDone())
        assertFalse(key.down(0, true))
        assertTrue(key.deferDone())
        assertTrue(key.deferDone())
        var count = 0
        assertTrue(key.up(false, true) { count++ })
        assertFalse(key.up(false, false) { count++ })
        assertEquals(1, count)
        assertFalse(key.deferDone())
    }

    @Test fun cancelledOrAbandonedImeActionIsDiscarded() {
        val key = KeypadSubmit()
        key.down(0, true)
        assertTrue(key.deferDone())
        assertTrue(key.up(true, false) { fail() })
        key.down(0, true)
        key.deferDone()
        key.reset()
        assertFalse(key.up(false, false) { fail() })
    }

    @Test fun heldKeySubmitsOnOneMatchingRelease() {
        val key = KeypadSubmit()
        var runs = 0
        assertFalse(key.up(false, false) { runs++ })
        repeat(6) { assertTrue(key.down(it, false)) }
        assertTrue(key.up(false, false) { runs++ })
        assertFalse(key.up(false, false) { runs++ })
        assertEquals(1, runs)
    }

    @Test fun cancellationOrCompositionNeverTriggersSubmission() {
        val key = KeypadSubmit()
        assertFalse(key.down(0, true))
        assertFalse(key.down(1, false))
        assertFalse(key.up(false, false) { fail() })
        assertTrue(key.down(0, false))
        assertTrue(key.up(false, true) { fail() })
        assertTrue(key.down(0, false))
        assertTrue(key.up(true, false) { fail() })
        assertFalse(key.up(false, false) { fail() })
    }
}
