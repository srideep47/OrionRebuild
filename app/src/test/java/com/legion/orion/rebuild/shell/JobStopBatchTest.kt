package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class JobStopBatchTest {
    private val first = ShellJob("a", "desk", "p", JobKind.Agent, "private", "private",
        OrionJobState.Running, 10, 11, mapOf("private" to "private"))
    private val second = first.copy(id = "b", kind = JobKind.Build)
    private val state = ShellState(jobs = listOf(first, second))
    private val batch = state.reviewJobStops()

    @Test fun identityAndMembershipMustStillMatch() {
        for (jobs in listOf(listOf(first), state.jobs + first.copy(id = "c"),
            listOf(first, second.copy(id = "c")), listOf(first, second.copy(windowId = "new")),
            listOf(first, second.copy(startedAt = 20)), listOf(first, second.copy(stopRequested = true)),
            listOf(first, second.copy(state = OrionJobState.Finished)))) {
            assertFalse(batch.currentIn(state.copy(jobs = jobs)))
        }
    }

    @Test fun approvalCyclesInvalidateTheReviewEvenAfterReturningToRunning() {
        val waiting = first.copy(state = OrionJobState.NeedsYou, requestId = "one", input = JobInput.Approval)
        val changed = state.copy(jobs = listOf(waiting, second))
        assertFalse(batch.currentIn(changed))
        assertFalse(changed.reviewJobStops().currentIn(state.copy(jobs = listOf(waiting.copy(requestId = "two"), second))))
        assertFalse(batch.currentIn(state.copy(jobs = listOf(first.copy(reviewGeneration = 2), second))))
    }

    @Test fun excludesHistoryAndAlreadyStoppingJobsAndIgnoresProgress() {
        val jobs = listOf(first.copy(summary = "later", updatedAt = 34), second,
            first.copy(id = "c", stopRequested = true), first.copy(id = "d", state = OrionJobState.Finished))
        assertTrue(batch.currentIn(state.copy(jobs = jobs)))
        assertEquals(listOf("a", "b"), batch.targets.map { it.id })
        assertFalse(batch.targets.toString().contains("private"))
        assertTrue(ShellState().reviewJobStops().targets.isEmpty())
    }
}
