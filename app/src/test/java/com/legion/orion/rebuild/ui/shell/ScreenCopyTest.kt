package com.legion.orion.rebuild.ui.shell

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ScreenCopyTest {
    @Test fun cancelledCopyKeepsBufferUntilLateCallback() = runBlocking {
        var recycled = 0
        lateinit var callback: (Int) -> Unit
        val target = ScreenCopyTarget("bitmap") { recycled++ }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            target.use { it.copy(5000) { _, done -> callback = done } }
        }
        job.cancelAndJoin()
        assertEquals(0, recycled)
        callback(0)
        callback(1)
        target.close()
        assertEquals(1, recycled)
    }

    @Test fun duplicateCompletionCannotReleaseNewWrite() = runBlocking {
        var recycled = 0
        val target = ScreenCopyTarget("bitmap") { recycled++ }
        lateinit var previous: (Int) -> Unit
        assertEquals(2, target.copy(500) { _, done -> previous = done; done(2) })
        assertEquals(1, target.copy(500) { _, done ->
            previous(3)
            done(1)
        })
        assertEquals(0, recycled)
        target.close()
        assertEquals(1, recycled)
    }

    @Test fun timeoutBoundsOutstandingBuffersAndRecovers() = runBlocking {
        val budget = ScreenCopyBudget()
        val callbacks = mutableListOf<(Int) -> Unit>()
        var freed = 0
        repeat(2) {
            val failure = runCatching {
                budget.allocate({ Any() }, { freed++ }).use { it.copy(20) { _, done -> callbacks.add(done) } }
            }.exceptionOrNull()
            assertTrue(failure is ScreenCopyFailure)
        }
        assertEquals(0, freed)
        repeat(100) {
            assertThrows(ScreenCopyFailure::class.java) { budget.allocate({ error("Unbounded") }, {}) }
        }
        callbacks.first()(0)
        budget.allocate({ Any() }, { freed++ }).close()
        callbacks.last()(0)
        assertEquals(3, freed)
    }

    @Test fun rejectionAndAllocationFailureReturnCapacity() = runBlocking {
        val budget = ScreenCopyBudget()
        var freed = 0
        repeat(5) {
            assertThrows(IllegalArgumentException::class.java) {
                budget.allocate<Any>({ throw IllegalArgumentException() }, {})
            }
            val failure = runCatching {
                budget.allocate({ Any() }, { freed++ }).use { it.copy(500) { _, _ -> error("Rejected") } }
            }.exceptionOrNull()
            assertEquals("Rejected", failure?.message)
        }
        assertEquals(5, freed)
    }
}
