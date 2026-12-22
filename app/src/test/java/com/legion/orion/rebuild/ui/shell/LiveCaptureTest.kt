package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.*
import org.junit.Test

class LiveCaptureTest {
    @Test fun focusLossAndReturnBeforeRecompositionStillRejectsOldFrames() {
        for (source in listOf(Vision.Screen, Vision.Front, Vision.Rear)) {
            val gate = LiveVisionGate()
            gate.select(source)
            assertNull(gate.capture)
            gate.focus(true)
            val before = requireNotNull(gate.capture)
            gate.focus(false)
            assertNull(gate.capture)
            gate.focus(true)
            before.enqueue { fail("stale frame") }
            var sent = false
            requireNotNull(gate.capture).enqueue { sent = true }
            assertTrue(sent)
        }
    }

    @Test fun stopWhilePausedDoesNotResume() {
        val gate = LiveVisionGate()
        gate.focus(true)
        gate.select(Vision.Front)
        val old = requireNotNull(gate.capture)
        gate.select(Vision.Rear)
        old.enqueue { fail("front frame after switching") }
        gate.focus(false)
        gate.select(Vision.Off)
        gate.focus(true)
        assertNull(gate.capture)
    }

    @Test fun duplicateFocusDoesNotRestartCamera() {
        val gate = LiveVisionGate()
        gate.focus(true)
        gate.select(Vision.Rear)
        val first = requireNotNull(gate.capture)
        gate.focus(true)
        assertSame(first, gate.capture)
        gate.select(Vision.Off)
        first.enqueue { fail("camera frame after stop") }
    }

    @Test fun recordingBlocksOtherWindowsAndCallUntilReleased() {
        val slot = LiveControlSlot()
        var recording = true
        val input = { recording }
        val remove = slot.registerInput(input)
        assertFalse(slot.busy(input))
        assertTrue(slot.busy { false })
        assertFalse(slot.reserveCall())
        recording = false
        assertTrue(slot.reserveCall())
        assertTrue(slot.busy(input))
        assertFalse(slot.reserveCall())
        slot.releaseCall()
        recording = true
        remove()
        assertFalse(slot.busy())
    }

    @Test fun oldCaptureCannotPublishAfterFocusOrCameraChange() {
        val gate = LiveVisionGate()
        gate.focus(true)
        gate.select(Vision.Front)
        val old = requireNotNull(gate.capture)
        assertEquals(FrameState.Waiting, old.state)
        old.report(FrameState.Queued)
        gate.focus(false)
        old.report(FrameState.Throttled)
        assertEquals(FrameState.Paused, old.state)
        gate.focus(true)
        val resumed = requireNotNull(gate.capture)
        gate.select(Vision.Rear)
        resumed.report(FrameState.Queued)
        assertEquals(FrameState.Waiting, gate.capture?.state)
        assertEquals(FrameState.Paused, resumed.state)
        assertNull(Vision.Off.indicator(FrameState.Queued))
    }

    @Test fun statusUpdatesKeepExistingSheetActionsBoundToTheirSource() {
        val capture = LiveVisionGate.Capture()
        val slot = LiveControlSlot()
        var stops = 0
        val controls = slot.install(true, false, Vision.Screen, {}, { stops++ }, {}, { capture.state })
        for (state in FrameState.entries) {
            capture.report(state)
            assertEquals(state, controls.frame())
            assertSame(controls, slot.current)
        }
        controls.stopSharing()
        controls.stopSharing()
        assertEquals(1, stops)
    }

    @Test fun screenRefreshUsesLastSuccessfulSendNotLastComparison() {
        var time = 0L
        val capture = LiveVisionGate.Capture { time }
        val jpeg = byteArrayOf(1, 2, 3)
        assertTrue(capture.needsUpload(jpeg))
        capture.report(FrameState.Queued, jpeg)
        for (tick in listOf(1L, 1000L, 3000L, 4999L)) {
            time = tick
            assertFalse(capture.needsUpload(jpeg.copyOf()))
        }
        time = 5000L
        assertTrue(capture.needsUpload(jpeg))
        capture.report(FrameState.Queued, jpeg)
        time = 4L
        assertTrue(capture.needsUpload(jpeg))
    }

    @Test fun onlyExactBoundedSuccessfulFramesAreHeld() {
        val capture = LiveVisionGate.Capture { 0L }
        val data = ByteArray(LiveUplink.JPEG_LIMIT)
        capture.report(FrameState.Queued, data)
        data[data.lastIndex] = 1
        assertTrue(capture.needsUpload(data))
        data[data.lastIndex] = 0
        assertFalse(capture.needsUpload(data))
        assertTrue(capture.needsUpload(data.copyOf(5)))
        val oversized = data.copyOf(data.size + 1)
        capture.report(FrameState.Queued, oversized)
        assertTrue(capture.needsUpload(oversized))
        for (state in listOf(FrameState.Waiting, FrameState.Throttled, FrameState.Paused)) {
            capture.report(FrameState.Queued, data)
            capture.report(state)
            assertTrue(capture.needsUpload(data))
        }
    }

    @Test fun focusAndSourceChangesRequireFirstFrameAndNeverSuppressCamera() {
        val gate = LiveVisionGate { 10L }
        gate.focus(true)
        val data = byteArrayOf(1, 2)
        gate.select(Vision.Screen)
        val original = checkNotNull(gate.capture)
        original.report(FrameState.Queued, data)
        assertFalse(original.needsUpload(data))
        gate.focus(false)
        gate.focus(true)
        assertFalse(original.needsUpload(byteArrayOf(3)))
        assertTrue(checkNotNull(gate.capture).needsUpload(data))
        for (source in listOf(Vision.Front, Vision.Rear, Vision.Screen)) {
            gate.select(source)
            val capture = checkNotNull(gate.capture)
            assertTrue(capture.needsUpload(data))
            capture.report(FrameState.Queued, data)
            assertEquals(source != Vision.Screen, capture.needsUpload(data))
        }
        assertEquals("Screen sharing", Vision.Screen.indicator(FrameState.Queued))
    }
}
