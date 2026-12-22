package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.ui.shell.attention
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class InterruptedRecoveryTest {
    private val project = Project("orbit", "Orbit", File("orbit"))
    private val projects = listOf(project)
    private val job = ShellJob("old", "w", "orbit", JobKind.Agent, "Test", "Test",
        OrionJobState.Interrupted, 1, 2, mapOf("provider" to "Claude"))
    private val owner = ShellWindow("w", WindowType.Agent, "orbit", "Orbit",
        jobIds = listOf(job.id), ui = job.details + ("view" to "chat"))
    private val state = ShellState(listOf(owner), listOf(job), recoveryPending = true)
    private val review = RestartReview.capture(job, state, projects)

    @Test fun dismissalOnlyAcknowledgesTheExactDisplayedBatch() {
        val late = job.copy(id = "late")
        val changed = job.copy(id = "changed")
        val live = state.copy(jobs = listOf(job, late, changed.copy(updatedAt = 5)))
        val partial = live.dismissInterrupted(listOf(job, changed))
        assertEquals(listOf(true, false, false), partial.jobs.map { it.seen })
        assertTrue(partial.recoveryPending)
        assertEquals(setOf("late", "changed"), partial.attention.map { it.id }.toSet())
        assertSame(partial, partial.dismissInterrupted(listOf(job, changed)))
        assertFalse(partial.dismissInterrupted(partial.jobs).recoveryPending)
    }

    @Test fun staleJobOrChangedWorkspaceCannotRestart() {
        assertEquals(owner, review.resolve(state, projects))
        assertNull(review.resolve(state, listOf(project.copy(root = File("different")))))
        assertNull(review.resolve(state, emptyList()))
        for (replacement in listOf(job.copy(updatedAt = 4), job.copy(seen = true),
            job.copy(details = emptyMap()), job.copy(state = OrionJobState.Failed))) {
            assertNull(review.resolve(state.copy(jobs = listOf(replacement)), projects))
        }
        for (replacement in listOf(owner.copy(projectId = "other"), owner.copy(open = false),
            owner.copy(ui = owner.ui + ("provider" to "Grok")), owner.copy(ui = owner.ui + ("view" to "terminal")),
            owner.copy(jobIds = owner.jobIds + "new"))) {
            assertNull(review.resolve(state.copy(windows = listOf(replacement)), projects))
        }
    }

    @Test fun newJobOrAcknowledgementBlocksARepeatedTap() {
        val fresh = job.copy(id = "active", state = OrionJobState.Running)
        assertNull(review.resolve(state.copy(jobs = listOf(job, fresh)), projects))
        assertNull(review.resolve(state.dismissInterrupted(listOf(job)), projects))
        val ended = job.copy(state = OrionJobState.Finished)
        val complete = state.copy(jobs = listOf(ended))
        assertNull(RestartReview.capture(ended, complete, projects).resolve(complete, projects))
    }

    @Test fun onlyTheExactReadyClientCanAcknowledgeRecovery() {
        assertTrue(review.agentReady(state, projects))
        assertFalse(review.agentReady(state.dismissInterrupted(listOf(job)), projects))
        assertFalse(review.agentReady(state.copy(jobs = listOf(job.copy(updatedAt = 9))), projects))
        assertFalse(review.agentReady(state.copy(windows = listOf(owner.copy(open = false))), projects))
        assertFalse(review.agentReady(state, listOf(project.copy(root = File("replacement")))))
        val closed = state.copy(windows = listOf(owner.copy(open = false)))
        assertTrue(RestartReview.capture(job, closed, projects).agentReady(state, projects))
    }

    @Test fun onlyTheRegisteredRunningTerminalIsAccepted() {
        val terminal = owner.copy(ui = owner.ui + ("view" to "terminal"))
        val original = state.copy(windows = listOf(terminal))
        val request = RestartReview.capture(job, original, projects)
        val child = job.copy(id = "fresh", details = job.details + (AGENT_TERMINAL to "true"),
            state = OrionJobState.Running)
        val launched = original.copy(windows = listOf(terminal.copy(jobIds = terminal.jobIds + child.id)),
            jobs = listOf(child, job))
        assertTrue(request.agentReady(launched, projects, child.id))
        assertFalse(request.agentReady(launched, projects, "wrong"))
        assertFalse(request.agentReady(launched, projects))
        for (invalid in listOf(child.copy(state = OrionJobState.Failed), child.copy(stopRequested = true),
            child.copy(windowId = "other"), child.copy(details = child.details + ("provider" to "Codex")))) {
            assertFalse(request.agentReady(launched.copy(jobs = listOf(invalid, job)), projects, child.id))
        }
    }

    @Test fun primaryRestartsBeforeExtraTabsWithStableOrdering() {
        val primary = job.copy(kind = JobKind.Terminal)
        val a = primary.copy(id = "a", details = mapOf("terminalTab" to "a"))
        val b = primary.copy(id = "b", details = mapOf("terminalTab" to "b"))
        assertEquals(listOf(primary, a, b), listOf(a, primary, b).primaryBeforeTabs())
    }
}
