package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatTurnTest {
    @Test fun editingAndPromotingQueuedMessagesKeepsTheirIdentityAndOtherMessages() {
        val first = UserMessage("first", "Same text", queued = true)
        val second = UserMessage("second", "Same text", queued = true)
        val third = UserMessage("third", "Later", queued = true)
        val queue = ArrayDeque(listOf(first, second, third))

        assertNull(queue.editQueuedMessage("unknown", "Ignored"))
        assertNull(queue.editQueuedMessage(second.key, "  "))
        assertEquals(second.copy(text = "Revised"), queue.editQueuedMessage(second.key, " Revised "))
        assertFalse(queue.moveQueuedMessageFirst("unknown"))
        assertTrue(queue.moveQueuedMessageFirst(second.key))
        assertEquals(listOf(second.copy(text = "Revised"), first, third), queue.toList())
    }
    @Test fun queuedPromptStartsBelowThePreviousReply() {
        val first = UserMessage("1", "Make a file")
        val queued = UserMessage("2", "Remember its name", queued = true)
        val reply = AgentText("3", "Made comet.txt", thought = false)
        val waiting = AgentChatState(Agent.Antigravity, items = listOf(first, queued, reply))

        val next = waiting.startTurn(queued)
        assertEquals(listOf(first, reply, queued.copy(queued = false)), next.items)
        assertEquals("Replied", next.turnSummary(queued.key, cancelled = false, failure = null))
        assertEquals("Stopped", next.turnSummary(queued.key, cancelled = true, failure = null))
    }

    @Test fun summaryUsesOnlyThisTurnsVisibleResponse() {
        val user = UserMessage("1", "Remember its name")
        val thought = AgentText("2", "Thinking", thought = true)
        val reply = AgentText("3", "comet.txt", thought = false)
        val state = AgentChatState(Agent.Antigravity, items = listOf(user, thought, reply))
        assertEquals("comet.txt", state.turnSummary(user.key, cancelled = false, failure = null))
        assertEquals("Provider unavailable", state.turnSummary(user.key, false, "Provider unavailable"))
    }

    @Test fun disconnectedComposersNeverQueueAndClosedAdaptersRejectInput() = kotlinx.coroutines.runBlocking {
        for (fail in listOf(true, false)) {
            val events = object : ChatEvents {
                override fun turnStarted(summary: String) = error("No real turns")
                override fun turnEnded(summary: String, failed: Boolean) {}
                override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) = error("No approvals")
                override fun permissionSettled() {}
            }
            val launch: suspend (List<String>) -> Process = { error("No processes") }
            val clients = listOf<NativeAgentChat>(
                ClaudeCliChat(this, launch, events, emptyList()),
                CodexAppChat(this, "/orbit", launch, events),
                AcpChat(Agent.Grok, this, "/orbit", launch, events),
                AcpChat(Agent.Antigravity, this, "/orbit", launch, events)
            )
            for (client in clients) {
                assertFalse(client.acceptDraft("unsent"))
                assertFalse(client.send("  "))
                assertTrue(client.state.value.items.isEmpty())
                assertTrue(client.send("explicit startup queue"))
                assertTrue(client.state.value.items.filterIsInstance<UserMessage>().single().queued)
                val queued = client.state.value.waitingText.single()
                assertTrue(client.editQueued(queued.key, "edited during startup"))
                assertEquals("edited during startup", client.state.value.waitingText.single().text)
                if (fail) {
                    client.start().join()
                    val ended = client.state.value
                    assertTrue(ended.ended)
                    assertEquals("edited during startup", ended.unsent.single().text)
                    assertFalse(ended.items.any { it is UserMessage })
                    assertFalse(client.editQueued(ended.unsent.single().key, "stale"))
                } else {
                    client.close()
                    assertTrue(client.state.value.unsent.isEmpty())
                    assertFalse(client.state.value.items.any { it is UserMessage })
                }
                assertFalse(client.send("late"))
                assertFalse(client.acceptDraft("late"))
                assertFalse(client.sendWithMedia("", listOf(java.io.File("fake.png"))))
            }
        }
    }

    @Test fun disconnectOnlyRecoversWaitingTextOnce() {
        val active = UserMessage("first", "Already started")
        val waiting = listOf(UserMessage("b", "Edited", true), UserMessage("c", "Last", true))
        val state = AgentChatState(Agent.Grok, connected = true).startTurn(active)
            .copy(items = listOf(active) + waiting, nextMessageKey = "c")
        val ended = state.disconnected(true).disconnected(true)
        assertEquals(waiting, ended.unsent)
        assertEquals(listOf(active), ended.items)
        assertFalse(ended.working || ended.connected || ended.nextMessageKey != null)
        assertTrue(state.disconnected(false).unsent.isEmpty())
    }

    @Test fun stalePromotionNeverChangesQueueOrder() {
        val original = UserMessage("active", "first")
        val message = UserMessage("selected", "next", true)
        val ahead = UserMessage("other", "queued", true)
        val state = AgentChatState(Agent.Grok, connected = true).startTurn(original)
        val queue = ArrayDeque(listOf(ahead, message))
        val tap = QueuePromotion(message, state)
        for (changed in listOf(state.copy(connected = false), state.copy(ended = true),
            state.finishTurn(), state.finishTurn().startTurn(ahead), state.copy(nextMessageKey = ahead.key))) {
            assertFalse(queue.promote(tap, changed) { it })
        }
        assertFalse(queue.promote(QueuePromotion(message.copy(text = "older"), state), state) { it })
        assertEquals(listOf(ahead, message), queue.toList())
        assertTrue(queue.promote(tap, state) { it })
        assertEquals(listOf(message, ahead), queue.toList())
    }
}
