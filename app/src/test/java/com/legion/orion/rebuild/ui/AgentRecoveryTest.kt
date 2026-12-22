package com.legion.orion.rebuild.ui

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class AgentRecoveryTest {
    private val start = AgentChatState(Agent.Claude)
    private val ready = start.copy(connected = true)

    @Test fun duplicatesWaitForOneConnectedClient() = runBlocking {
        val sessions = AgentRecovery(this)
        val state = MutableStateFlow(start)
        var count = 0
        repeat(20) { sessions.observe("w", state, { true }) { count++ } }
        yield()
        assertTrue(sessions.pending("w"))
        assertEquals(0, count)
        state.value = ready
        withTimeout(2000) { while (sessions.pending("w")) yield() }
        assertEquals(1, count)
    }

    @Test fun failuresReplacementAndTimeoutDoNotConsumeRetry() = runBlocking {
        val sessions = AgentRecovery(this, 50)
        val old = MutableStateFlow(start)
        sessions.observe("w", old, { true }) { fail() }
        sessions.cancel("w")
        old.value = ready
        suspend fun checkAttempt(frame: AgentChatState, current: Boolean) {
            sessions.observe("w", MutableStateFlow(frame), { current }) { fail() }
            withTimeout(2000) { while (sessions.pending("w")) delay(1) }
        }
        checkAttempt(start.copy(ended = true), true)
        checkAttempt(ready.copy(ended = true), true)
        checkAttempt(ready, false)
        checkAttempt(start, true)
        val done = CompletableDeferred<Unit>()
        sessions.observe("w", MutableStateFlow(ready), { true }) { done.complete(Unit) }
        withTimeout(2000) { done.await() }
    }
}
