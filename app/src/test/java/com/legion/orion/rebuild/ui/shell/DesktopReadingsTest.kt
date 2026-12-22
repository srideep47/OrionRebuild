package com.legion.orion.rebuild.ui.shell

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class DesktopReadingsTest {
    @Test fun sharesOneOffThreadSampleAndForgetsWhenHidden() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val caller = Thread.currentThread()
        val count = AtomicInteger()
        try {
            withTimeout(5000) {
                val readings = owner.visibleReadings(60_000) { Thread.currentThread() to count.incrementAndGet() }
                assertEquals(0, count.get())
                val visible = launch(start = CoroutineStart.UNDISPATCHED) { readings.collect {} }
                val first = readings.filterNotNull().first()
                assertNotSame(caller, first.first)
                assertEquals(1, first.second)
                assertSame(first, readings.filterNotNull().first())
                visible.cancelAndJoin()
                // Collecting again here can keep WhileSubscribed alive before it resets.
                // Observe the cached value without adding a subscriber.
                while (readings.value != null) delay(1)
                assertEquals(1, count.get())
                assertEquals(2, readings.filterNotNull().first().second)
            }
        } finally {
            owner.cancel()
        }
    }

    @Test fun serviceFailureRetriesWithoutAnotherSubscription() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val calls = AtomicInteger()
            val readings = owner.visibleReadings(10) {
                if (calls.incrementAndGet() == 1) error("service not ready")
                "ready"
            }
            assertEquals("ready", withTimeout(5000) { readings.filterNotNull().first() })
        } finally {
            owner.cancel()
        }
    }
}
