package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.*
import org.junit.Test

class LiveCameraCycleTest {
    private class Driver {
        val timers = mutableMapOf<Runnable, Long>()
        val finished = mutableListOf<String?>()
        val cycle = LiveCameraCycle(
            { timer, delay -> check(timers.isEmpty()); timers[timer] = delay },
            { timers.remove(it) },
            { finished.add(it) },
        )
        fun setup() {
            assertTrue(cycle.start())
            assertTrue(cycle.opened())
            assertTrue(cycle.configured())
        }
    }

    @Test fun oneRequestAtATimeAndLateFailureCannotStopReplacement() {
        val d = Driver()
        d.setup()
        val first = checkNotNull(d.cycle.request())
        repeat(100) { assertNull(d.cycle.request()) }
        assertEquals(5000L, d.timers[first])
        assertTrue(d.cycle.received())
        assertFalse(d.cycle.received())
        val next = checkNotNull(d.cycle.request())
        first.run()
        d.cycle.fail("late", first)
        assertSame(next, d.timers.keys.single())
        assertTrue(d.cycle.received())
        assertTrue(d.timers.isEmpty())
        assertTrue(d.finished.isEmpty())
    }

    @Test fun timeoutsRetireOnlyTheirOwnPhase() {
        for (step in 0..2) {
            val d = Driver()
            assertTrue(d.cycle.start())
            val opening = d.timers.keys.single()
            if (step >= 1) {
                assertTrue(d.cycle.opened())
                opening.run()
                assertFalse(d.cycle.closed)
            }
            if (step == 2) {
                val configuring = d.timers.keys.single()
                assertTrue(d.cycle.configured())
                configuring.run()
                assertTrue(d.cycle.idle)
                assertNotNull(d.cycle.request())
            }
            val timer = d.timers.keys.single()
            timer.run()
            timer.run()
            d.cycle.close()
            d.cycle.fail("late")
            assertTrue(d.cycle.closed)
            assertNotNull(d.finished.single())
            assertFalse(d.cycle.opened())
            assertFalse(d.cycle.configured())
            assertFalse(d.cycle.received())
            assertNull(d.cycle.request())
            assertTrue(d.timers.isEmpty())
        }
    }

    @Test fun stoppingAtAnyPhaseIsSilentAndFinal() {
        for (step in 0..4) {
            val d = Driver()
            if (step >= 1) d.cycle.start()
            if (step >= 2) d.cycle.opened()
            if (step >= 3) d.cycle.configured()
            if (step >= 4) d.cycle.request()
            val old = d.timers.keys.firstOrNull()
            d.cycle.close()
            old?.run()
            d.cycle.close()
            assertFalse(d.cycle.start())
            assertTrue(d.timers.isEmpty())
            assertNull(d.finished.single())
        }
    }

    @Test fun frameFailureOnlyAppliesWhilePending() {
        val d = Driver()
        d.setup()
        val current = checkNotNull(d.cycle.request())
        d.cycle.fail("failed", current)
        assertEquals("failed", d.finished.single())
        assertFalse(d.cycle.received())
        assertTrue(d.timers.isEmpty())
    }
}
