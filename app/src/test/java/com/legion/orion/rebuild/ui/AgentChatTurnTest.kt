package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentChatTurnTest {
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
}
