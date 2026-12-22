package com.legion.orion.rebuild.ui

import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class MessageEditTest {
    private val queued = UserMessage("same-key", "before", true)
    private val sent = queued.copy(queued = false)
    private class Fake(message: UserMessage) : NativeAgentChat {
        override val state = MutableStateFlow(AgentChatState(Agent.Codex, items = listOf(message), connected = true))
        var edited = 0
        var sentCount = 0
        override fun editQueued(key: String, text: String): Boolean {
            check(Thread.holdsLock(this))
            edited++
            return true
        }
        override fun sendWithMedia(text: String, mediaFiles: List<File>): Boolean {
            check(Thread.holdsLock(this))
            sentCount++
            return true
        }
        override fun start(): Job = error("unused")
        override fun close() = Unit
        override fun choose(itemKey: String, optionId: String) = error("unused")
        override fun cancel() = Unit
        override fun sendNow(request: QueuePromotion) = error("unused")
    }

    @Test fun queueAdvanceOrChangedTextNeverTurnsAnEditIntoASend() {
        val client = Fake(queued)
        val edit = MessageEdit(queued, client)
        edit.text = "changed"
        for (item in listOf(sent, queued.copy(text = "different"), queued.copy(key = "new"))) {
            client.state.value = client.state.value.copy(items = listOf(item))
            assertFalse(edit.applyTo(client))
        }
        assertEquals("changed", edit.text)
        assertEquals(0, client.edited + client.sentCount)
    }

    @Test fun replacementAndRestoredTextCannotReuseAnOldMessageKey() {
        val client = Fake(sent)
        val replacement = Fake(sent)
        val edit = MessageEdit(sent, client)
        assertFalse(edit.applyTo(replacement))
        val restored = requireNotNull(MessageEdit.saver.restore("restored"))
        assertFalse(restored.applyTo(client))
        assertEquals("restored", restored.text)
        client.state.value = client.state.value.copy(ended = true)
        assertFalse(edit.applyTo(client))
        assertEquals(0, client.sentCount + replacement.sentCount)
    }

    @Test fun acceptedActionsRunOnceAndKeepTheirOriginalMeaning() {
        for (message in listOf(queued, sent)) {
            val client = Fake(message)
            val edit = MessageEdit(message, client)
            edit.text = "new text"
            assertTrue(edit.applyTo(client))
            assertFalse(edit.applyTo(client))
            assertEquals(if (message.queued) 1 else 0, client.edited)
            assertEquals(if (message.queued) 0 else 1, client.sentCount)
        }
    }
}
