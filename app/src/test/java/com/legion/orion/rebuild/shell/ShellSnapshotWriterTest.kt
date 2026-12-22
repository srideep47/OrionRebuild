package com.legion.orion.rebuild.shell

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ShellSnapshotWriterTest {
    @Test fun laterNavigationCannotRemoveOrOvertakeAnAcceptedCheckpoint() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = CopyOnWriteArrayList<Long>()
        val writer = ShellSnapshotWriter({
            if (it.navigationVersion == 1L) {
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS))
            }
            writes.add(it.navigationVersion)
        }) { throw it }
        val saved = CompletableDeferred<Unit>()
        writer.checkpointAsync(ShellState(navigationVersion = 1), saved)
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertFalse(saved.isCompleted)
            writer.enqueue(ShellState(navigationVersion = 2), viewOnly = true)
        } finally {
            release.countDown()
        }
        withTimeout(3000) { saved.await() }
        writer.checkpoint(ShellState(navigationVersion = 3))
        assertEquals(1L, writes.first())
        assertEquals(3L, writes.last())
        assertEquals(writes.sorted(), writes.toList())
    }

    @Test fun failedCheckpointPreventsWorkAndNextSaveStillSucceeds() = runBlocking {
        val writer = ShellSnapshotWriter({ if (it.navigationVersion == 1L) error("disk full") }) { throw it }
        val failed = CompletableDeferred<Unit>()
        var ran = false
        writer.checkpointAsync(ShellState(navigationVersion = 1), failed)
        val failure = runCatching { withTimeout(3000) { failed.await() }; ran = true }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(ran)
        val replay = CompletableDeferred<Unit>()
        writer.checkpointAsync(ShellState(navigationVersion = 2), replay)
        withTimeout(3000) { replay.await() }
    }
}
