package com.legion.orion.rebuild.ui.shell

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LiveAudioStreamsTest {
    @Test(timeout = 4000) fun muteSuspendsCaptureAndRejectsOldSamplesAfterUnmute() = runBlocking {
        val gate = LiveMicGate()
        val old = gate.awaitCapture()
        gate.mute(true)
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitCapture() }
        assertFalse(waiter.isCompleted)
        gate.sendIfCurrent(old) { fail("Muted sample sent") }
        gate.mute(false)
        val current = waiter.await()
        assertNotSame(old, current)
        gate.sendIfCurrent(old) { fail("Previous capture sent") }
        var sent = false
        gate.sendIfCurrent(current) { sent = true }
        assertTrue(sent)
    }

    @Test(timeout = 4000) fun bargeInDuringWriteFlushesBeforeTheNextTurn() = runBlocking {
        val queue = LivePlayback()
        val events = mutableListOf<Int>()
        queue.offer(ByteArray(3000) { 1 })
        queue.offer(byteArrayOf(2, 2))
        val player = launch(start = CoroutineStart.UNDISPATCHED) {
            queue.drain({ events.add(0) }) { data, offset, size ->
                events.add(data[offset].toInt())
                if (events.size == 1) {
                    assertEquals(960, size)
                    queue.interrupt()
                    queue.offer(byteArrayOf(3, 4))
                }
                1
            }
        }
        assertEquals(listOf(1, 0, 3, 4), events)
        player.cancelAndJoin()
    }

    @Test(timeout = 4000) fun idlePlayerSuspendsAndInterruptWakesIt() = runBlocking {
        val queue = LivePlayback()
        val flushed = CompletableDeferred<Unit>()
        val player = launch(start = CoroutineStart.UNDISPATCHED) {
            queue.drain({ flushed.complete(Unit) }) { _, _, _ -> error("Unexpected audio") }
        }
        assertFalse(flushed.isCompleted)
        queue.interrupt()
        flushed.await()
        queue.close()
        player.join()
        assertFalse(queue.offer(byteArrayOf(1, 2)))
    }

    @Test fun byteAndSlotLimitsReleaseOnInterruptOrClose() {
        val queue = LivePlayback()
        assertFalse(queue.offer(ByteArray(0)))
        assertFalse(queue.offer(ByteArray(3)))
        assertTrue(queue.offer(ByteArray(MAX_LIVE_PCM_BYTES)))
        assertFalse(queue.offer(ByteArray(2)))
        assertEquals(MAX_LIVE_PCM_BYTES, queue.retainedBytes)
        queue.interrupt()
        assertEquals(0, queue.retainedBytes)
        repeat(159) { assertTrue(queue.offer(ByteArray(2))) }
        assertFalse(queue.offer(ByteArray(2)))
        assertEquals(318, queue.retainedBytes)
        queue.close()
        assertEquals(0, queue.retainedBytes)
        assertFalse(queue.offer(ByteArray(2)))
        assertEquals(0, queue.retainedBytes)
    }

    @Test(timeout = 4000) fun partialWritesRetainWholeBlockAndDeliverExactBytes() = runBlocking {
        val queue = LivePlayback()
        val source = ByteArray(MAX_LIVE_PCM_BYTES) { it.toByte() }
        assertTrue(queue.offer(source))
        var processed = 0
        val player = launch(start = CoroutineStart.UNDISPATCHED) {
            queue.drain({ fail() }) { data, offset, count ->
                assertEquals(source.size, queue.retainedBytes)
                assertFalse(queue.offer(ByteArray(2)))
                assertEquals(processed, offset)
                assertSame(source, data)
                minOf(414, count).also { processed += it }
            }
        }
        assertEquals(source.size, processed)
        assertEquals(0, queue.retainedBytes)
        player.cancelAndJoin()
    }

    @Test(timeout = 4000) fun failedWriterReleasesActiveAndQueuedBlocks() = runBlocking {
        val queue = LivePlayback()
        repeat(3) { assertTrue(queue.offer(ByteArray(960))) }
        val error = runCatching { queue.drain({}) { _, _, _ -> 0 } }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(0, queue.retainedBytes)
        assertFalse(queue.offer(ByteArray(2)))
    }

    @Test(timeout = 4000) fun cancelWhileWaitingForDeliveryReclaimsTheReservation() = runBlocking {
        val queue = LivePlayback()
        val player = launch(start = CoroutineStart.UNDISPATCHED) {
            queue.drain({ fail() }) { _, _, _ -> error("Canceled audio reached writer") }
        }
        assertTrue(queue.offer(ByteArray(4096)))
        player.cancelAndJoin()
        assertEquals(0, queue.retainedBytes)
    }
}
