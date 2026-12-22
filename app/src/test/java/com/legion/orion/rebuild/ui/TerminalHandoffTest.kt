package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class TerminalHandoffTest {
    private val window = ShellWindow("w", WindowType.Agent, "orbit", "Codex",
        ui = mapOf("provider" to "Codex", "view" to "terminal"))
    private val job = ShellJob("a", "w", "orbit", JobKind.Agent, "Test", "", OrionJobState.Running,
        1L, 1L, mapOf(AGENT_TERMINAL to "true", "provider" to "Codex"))
    private val done = job.copy(state = OrionJobState.Finished)
    private val state = ShellState(windows = listOf(window), jobs = listOf(job))
    private fun outcome(vararg jobs: ShellJob) =
        state.copy(jobs = jobs.toList()).terminalExit(window, Agent.Codex, job)

    @Test fun onlyNormalExitResumes() {
        assertEquals(HandoffResult.Waiting, outcome(job.copy(state = OrionJobState.NeedsYou)))
        assertEquals(HandoffResult.Ready, outcome(done))
        assertEquals(HandoffResult.Failed, outcome(job.copy(state = OrionJobState.Failed)))
        assertEquals(HandoffResult.Failed, outcome(job.copy(state = OrionJobState.Interrupted)))
    }

    @Test fun stopDoesNotResumeEvenIfRunningUpdateWasSkipped() {
        assertEquals(HandoffResult.Cancelled, outcome(job.copy(stopRequested = true)))
        assertEquals(HandoffResult.Cancelled, outcome(done.copy(details = job.details + (TERMINAL_STOPPED to "true"))))
    }

    @Test fun missingReplacedAndMismatchedJobsCancelTheWait() {
        assertEquals(HandoffResult.Changed, outcome())
        assertEquals(HandoffResult.Changed, outcome(done.copy(id = "b"), done))
        assertEquals(HandoffResult.Changed, outcome(done.copy(projectId = "other")))
        assertEquals(HandoffResult.Changed, outcome(done.copy(details = job.details + ("provider" to "Grok"))))
        assertEquals(HandoffResult.Ready, outcome(job.copy(windowId = "other"), done))
    }

    @Test fun cancelWinsWhenExitWasPublishedInTheSameTurn() = runBlocking {
        val states = MutableStateFlow(state)
        val waits = TerminalHandoffs(states)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { waits.await(window, Agent.Codex, job) }
        states.value = state.copy(jobs = listOf(done))
        waits.cancel(window.id)
        assertEquals(HandoffResult.Cancelled, pending.await())
        assertFalse(waits.pending(window.id))
    }

    @Test fun changingWorkspaceAbandonsWaitWithoutStoppingTheJob() = runBlocking {
        val states = MutableStateFlow(state)
        val waits = TerminalHandoffs(states)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { waits.await(window, Agent.Codex, job) }
        states.value = state.copy(windows = listOf(window.copy(projectId = "elsewhere")))
        assertEquals(HandoffResult.Changed, withTimeout(2000) { pending.await() })
        assertTrue(states.value.jobs.single().active)
        assertFalse(waits.pending(window.id))
    }

    @Test fun cancellationAndCoroutineDisposalReleaseSlot() = runBlocking {
        val waits = TerminalHandoffs(MutableStateFlow(state))
        val first = async(start = CoroutineStart.UNDISPATCHED) { waits.await(window, Agent.Codex, job) }
        assertTrue(waits.pending(window.id))
        assertEquals(HandoffResult.Cancelled, waits.await(window, Agent.Codex, job))
        waits.cancel(window.id)
        assertEquals(HandoffResult.Cancelled, first.await())
        assertFalse(waits.pending(window.id))
        val next = async(start = CoroutineStart.UNDISPATCHED) { waits.await(window, Agent.Codex, job) }
        next.cancelAndJoin()
        assertFalse(waits.pending(window.id))
    }
}
