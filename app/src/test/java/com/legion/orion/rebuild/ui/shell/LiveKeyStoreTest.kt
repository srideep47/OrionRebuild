package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.ui.VoicePermission
import org.junit.Assert.*
import org.junit.Test

class LiveKeyStoreTest {
    private var value = "synthetic-A"
    private val store = LiveKeyStore({ value }, { value = it })

    @Test fun replacementDuringPermissionAndReturnToOriginalInvalidateOldTap() {
        val old = store.load()
        val microphone = VoicePermission<LiveKeyStore.Revision>()
        assertTrue(microphone.request(old) {})
        val next = requireNotNull(store.update(old, "synthetic-B"))
        assertFalse(requireNotNull(microphone.finish()).start { fail() })
        assertNull(store.update(old, ""))
        val again = requireNotNull(store.update(next, "synthetic-A"))
        assertFalse(old.canStart)
        assertFalse(old.start { fail() })
        assertTrue(again.start { assertEquals("synthetic-A", it) })
    }

    @Test fun failedCommitBlocksStartEvenIfMemoryChanged() {
        var failWrite = true
        val key = LiveKeyStore({ value }, { value = it; check(!failWrite) })
        val old = key.load()
        val failed = requireNotNull(key.update(old, ""))
        assertSame(failed, key.load())
        assertEquals(LiveKeyStore.Status.Unavailable, failed.status)
        assertFalse(old.start { fail() })
        assertFalse(failed.start { fail() })
        failWrite = false
        val cleared = requireNotNull(key.update(failed, ""))
        assertEquals(LiveKeyStore.Status.Empty, cleared.status)
        assertFalse(cleared.canStart)
        assertTrue(requireNotNull(key.update(cleared, "fixture")).canStart)
    }

    @Test fun unexpectedRecordChangeOrReadFailureNeverStarts() {
        val selected = store.load()
        value = "synthetic-B"
        assertFalse(selected.start { fail() })
        assertFalse(selected.current)
        val broken = LiveKeyStore({ error("unavailable") }, {})
        assertFalse(broken.load().canStart)
        val mismatch = LiveKeyStore({ "old" }, {})
        assertFalse(requireNotNull(mismatch.update(mismatch.load(), "new")).canStart)
    }

    @Test fun oneWindowCannotRemoveAnotherWindowsReplacement() {
        val first = store.load()
        val other = store.load()
        val current = requireNotNull(store.update(first, "changed"))
        assertNull(store.update(other, ""))
        assertTrue(current.start { assertEquals("changed", it) })
        assertFalse(requireNotNull(store.update(current, "")).canStart)
        assertFalse(current.start { fail() })
    }

    @Test fun activeObserversEndBeforeWriteAndClosedOnesDetach() {
        var ends = 0
        val live = LiveKeyStore({ value }, {
            assertEquals(1, ends)
            value = it
        })
        val current = live.load()
        current.onInvalidated { fail() }.dispose()
        current.onInvalidated { assertFalse(current.canStart); ends++ }
        val next = requireNotNull(live.update(current, "new"))
        assertEquals(1, ends)
        current.onInvalidated { ends++ }
        assertEquals(2, ends)
        assertTrue(next.canStart)
    }

    @Test fun failedWriteAndUnexpectedRecordBothEndTheirSessions() {
        var ends = 0
        val broken = LiveKeyStore({ value }, { error("commit failed") })
        val one = broken.load()
        one.onInvalidated { ends++ }
        assertFalse(requireNotNull(broken.update(one, "")).canStart)
        val two = store.load()
        two.onInvalidated { ends++ }
        value = "unexpected"
        assertFalse(two.start { fail() })
        assertEquals(2, ends)
    }

    @Test fun interruptedReviewExcludesQueuedSpeechAndRetainsOriginalDestination() {
        val original = DraftDestination("Claude", "chat", "", "")
        val key = store.load()
        val input = LiveInput(original) { key.canStart }
        input.capture("review")!!()
        val queued = input.capture(" late")!!
        store.update(key, "")
        queued()
        val draft = requireNotNull(input.finish(true))
        assertEquals("review", draft.text)
        assertEquals(original, draft.origin)
        assertNull(input.capture("after close"))
    }
}
