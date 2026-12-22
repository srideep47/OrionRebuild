package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ActivityJobTargetTest {
    private val job = ShellJob("j", "w", "p", JobKind.Agent, "Review", "Waiting",
        OrionJobState.NeedsYou, 1, 2, requestId = "r")
    private val window = ShellWindow("w", WindowType.Agent, "p", "Chat", listOf("j"))
    private val shell = ShellState(windows = listOf(window), jobs = listOf(job))
    private val projects = listOf(Project("p", "Project", File("workspace")))
    private val target = ActivityJobTarget.capture(job, ActivityPage.Running, shell, projects)
    private fun resolve(state: ShellState, roots: List<Project> = projects) =
        target.resolve(state, roots, ActivitySections(state))

    @Test fun runningReviewIsReadOnlyAndAllowsProgress() {
        val updated = job.copy(summary = "Updated", updatedAt = 42)
        val state = shell.copy(jobs = listOf(updated), windows = listOf(window.copy(scroll = 12)))
        assertSame(updated, resolve(state))
        assertFalse(updated.seen)
        assertNull(state.activeId)
        assertEquals(listOf(updated), ActivitySections(state).attention)
    }

    @Test fun staleReplacedAndAmbiguousJobsFailClosed() {
        for (other in listOf(job.copy(requestId = "new"), job.copy(reviewGeneration = 2),
            job.copy(state = OrionJobState.Finished), job.copy(startedAt = 4), job.copy(windowId = "x"))) {
            assertNull(resolve(shell.copy(jobs = listOf(other))))
        }
        assertNull(resolve(shell.copy(jobs = emptyList())))
        assertNull(resolve(shell.copy(jobs = listOf(job, job))))
    }

    @Test fun movedOwnersAndReboundProjectsRequireReselection() {
        assertNull(resolve(shell.copy(windows = emptyList())))
        assertNull(resolve(shell.copy(windows = listOf(window.copy(jobIds = emptyList())))))
        assertNull(resolve(shell.copy(windows = listOf(window.copy(ui = mapOf("provider" to "other"))))))
        assertNull(resolve(shell, listOf(projects.single().copy(root = File("elsewhere")))))
    }

    @Test fun archivedInterruptionCanBeInspectedUntilItsOwnerIsRecreated() {
        val interrupted = job.copy(state = OrionJobState.Interrupted)
        val history = ShellState(jobs = listOf(interrupted))
        val selected = ActivityJobTarget.capture(interrupted, ActivityPage.Attention, history, projects)
        assertSame(interrupted, selected.resolve(history, projects, ActivitySections(history)))
        val restored = history.copy(windows = listOf(window))
        assertNull(selected.resolve(restored, projects, ActivitySections(restored)))
    }

    @Test fun individualFailuresRouteBySeenStateEvenInMixedResults() {
        for (seen in listOf(true, false)) {
            val failure = job.copy(state = OrionJobState.Failed, seen = seen)
            val page = WorkspaceJobFilter.Failed.page(listOf(failure))
            assertEquals(if (seen) ActivityPage.History else ActivityPage.Attention, page)
            val state = shell.copy(jobs = listOf(failure, failure.copy(id = "other", seen = !seen)))
            val selected = ActivityJobTarget.capture(failure, page, state, projects)
            assertSame(failure, selected.resolve(state, projects, ActivitySections(state)))
            val changed = state.copy(jobs = listOf(failure.copy(seen = !seen)))
            assertNull(selected.resolve(changed, projects, ActivitySections(changed)))
        }
    }
}
