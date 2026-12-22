package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.shell.isAgentStopCommand
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class AgentJobStopTest {
    private val owner = ShellWindow("chat", WindowType.Agent, "project", "Chat", listOf("a", "b"),
        ui = mapOf(ASK_ORION to "1", "provider" to "Claude", "min" to "1"))
    private val job = ShellJob("a", "chat", "project", JobKind.Agent, "Agent", "private",
        OrionJobState.Running, 12, 13, mapOf("provider" to "Claude"))
    private val initial = ShellState(windows = listOf(owner), jobs = listOf(job, job.copy(id = "b")))
    private val review = initial.agentJobStops().first()

    @Test fun sameTitleDoesNotRetargetAnotherJob() {
        assertEquals(listOf("a", "b"), initial.agentJobStops().map { it.id })
        assertFalse(review.currentIn(initial.copy(jobs = initial.jobs.drop(1))))
        assertFalse(review.toString().contains("private"))
        assertTrue(review.currentIn(initial.copy(jobs = listOf(job.copy(summary = "later", updatedAt = 30)))))
        assertFalse(review.currentIn(initial.copy(jobs = listOf(job.copy(startedAt = 30)))))
    }

    @Test fun returnedToRunningAndChangedBuildInvalidateOldStop() {
        val settled = job.copy(reviewGeneration = 1)
        val changed = owner.copy(ui = owner.ui + ("agentBuild" to "source"))
        assertFalse(review.currentIn(initial.copy(jobs = listOf(settled))))
        assertFalse(review.currentIn(initial.copy(windows = listOf(changed))))
        assertTrue(initial.copy(jobs = listOf(settled)).agentJobStops().single()
            .currentIn(initial.copy(jobs = listOf(settled))))
    }

    @Test fun staleApprovalOrClosedProcessIsRejected() {
        val approval = job.copy(state = OrionJobState.NeedsYou, input = JobInput.Approval, requestId = "first")
        val waiting = initial.copy(jobs = listOf(approval))
        assertFalse(review.currentIn(waiting))
        val choice = waiting.agentJobStops().single()
        assertFalse(choice.currentIn(waiting.copy(jobs = listOf(approval.copy(requestId = "next")))))
        for (blocked in listOf(job.copy(stopRequested = true), job.copy(state = OrionJobState.Finished),
            job.copy(kind = JobKind.Terminal), job.copy(details = mapOf("provider" to "Codex")))) {
            assertTrue(initial.copy(jobs = listOf(blocked)).agentJobStops().isEmpty())
        }
    }

    @Test fun unrelatedWindowsAndStaleOwnershipAreExcluded() {
        for (changed in listOf(owner.copy(jobIds = emptyList()), owner.copy(projectId = "different"),
            owner.copy(ui = owner.ui - ASK_ORION), owner.copy(type = WindowType.Editor))) {
            assertFalse(review.currentIn(initial.copy(windows = listOf(changed))))
        }
    }

    @Test fun onlyExplicitJobCommandsOpenReview() {
        assertTrue(isAgentStopCommand("Orion, please stop one job."))
        for (other in listOf("stop reading", "stop all", "stop", "cancel", "stop job after building"))
            assertFalse(isAgentStopCommand(other))
    }
}
