package com.legion.orion.rebuild.ui.shell

import org.junit.Assert.*
import org.junit.Test

class LiveControlSlotTest {
    private val slot = LiveControlSlot()
    private val events = mutableListOf<String>()
    private fun bind(owner: String, live: Boolean = true, source: Vision = Vision.Front) =
        slot.install(live, false, source, { events += "$owner mute" }, { events += "$owner stop" },
            { events += "$owner end" })

    @Test fun replacementInvalidatesEveryActionAndOldDisposal() {
        val first = bind("old")
        val next = bind("new")
        first.toggleMute()
        first.stopSharing()
        first.endCall()
        first.detach()
        assertSame(next, slot.current)
        assertTrue(events.isEmpty())
        next.endCall()
        assertEquals(listOf("new end"), events)
    }

    @Test fun tapsAreClaimedOnceAndHangupInvalidatesCallbacks() {
        val controls = bind("call")
        repeat(2) { controls.toggleMute(); controls.stopSharing(); controls.endCall() }
        assertEquals(listOf("call mute", "call stop", "call end"), events)
        assertNull(slot.current)
    }

    @Test fun connectingCallCanEndWithoutStartingACapture() {
        val controls = bind("pending", live = false, source = Vision.Off)
        controls.toggleMute()
        controls.stopSharing()
        controls.endCall()
        assertEquals(listOf("pending end"), events)
    }

    @Test fun detachedSheetCallbacksCannotModifyAClosedSession() {
        val controls = bind("gone", source = Vision.Screen)
        controls.detach()
        controls.stopSharing()
        controls.toggleMute()
        controls.endCall()
        assertTrue(events.isEmpty())
    }

    @Test fun pendingPermissionBlocksLiveAndNarrationUntilCleared() {
        var waiting = true
        val remove = slot.registerPermission { waiting }
        assertFalse(slot.reserveCall())
        assertTrue(slot.conflict()!!.contains("permission"))
        assertNull(slot.prompt)
        waiting = false
        assertTrue(slot.reserveCall())
        assertTrue(slot.conflict()!!.contains("connecting"))
        bind("live")
        assertTrue(slot.conflict()!!.contains("active Gemini Live"))
        remove()
    }

    @Test fun stalePromptCannotStopAnotherUtteranceOrDismissItsPrompt() {
        val release = slot.registerReading { events += "first" }
        assertFalse(slot.reserveCall())
        assertNull(slot.prompt)
        assertTrue(slot.conflict()!!.contains("reading aloud"))
        val old = slot.prompt!!
        release()
        assertNull(slot.prompt)
        val finish = slot.registerReading { events += "second" }
        slot.conflict()
        val next = slot.prompt!!
        old.stop()
        old.dismiss()
        release()
        assertSame(next, slot.prompt)
        assertTrue(events.isEmpty())
        next.stop()
        next.stop()
        assertEquals(listOf("second"), events)
        finish()
        assertFalse(slot.busy())
    }

    @Test fun keepingPlaybackDoesNotTransferOwnership() {
        val finish = slot.registerReading { events += "cancel" }
        slot.conflict()
        val token = slot.prompt!!
        token.dismiss()
        token.stop()
        assertTrue(events.isEmpty())
        assertNull(slot.prompt)
        assertTrue(slot.busy())
        finish()
        assertFalse(slot.busy())
    }
}
