package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.shell.taskTimeline
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class WorkspaceReviewTest {
    private val agent = ShellWindow("window", WindowType.Agent, "drive", "Orion Agent",
        jobIds = listOf("turn"), ui = mapOf("provider" to "Orion", "customProject" to "orbit",
            "jobId" to "old", "min" to "1"))
    private val job = ShellJob("turn", agent.id, "drive", JobKind.Agent, agent.title, "Running",
        OrionJobState.Running, 1, 1, mapOf("provider" to "Orion"))
    private val state = ShellState(windows = listOf(agent), jobs = listOf(job))
    private val waiting = state.beginReview(job.id, "orbit", "request", 2)
    private val pending = waiting.jobs.single()

    @Test fun reviewRestoresOnlyOwnerAndDoesNotSelectAnOutputLog() {
        assertTrue(pending.reviewPending)
        assertEquals(JobInput.Review, pending.input)
        assertEquals("orbit", pending.reviewProjectId)
        val target = requireNotNull(waiting.reviewNavigation(pending).state.activeWindow)
        assertEquals(agent.id, target.id)
        assertNull(target.ui["min"])
        assertNull(target.ui["jobId"])
    }

    @Test fun ordinaryCustomChatOnlyAppearsInRecentTasksWhileReviewing() {
        assertTrue(state.taskTimeline().isEmpty())
        assertEquals(pending, waiting.taskTimeline().single().single().job)
        val resumed = waiting.endReview(job.id, "request", 3)
        assertTrue(resumed.taskTimeline().isEmpty())
        assertEquals(OrionJobState.Running, resumed.jobs.single().state)
        assertNull(resumed.jobs.single().requestId)
        assertNull(resumed.jobs.single().reviewProjectId)
    }

    @Test fun staleNavigationAndCleanupCannotReachNextReview() {
        val next = waiting.endReview(job.id, "request", 3).beginReview(job.id, "orbit", "next", 4)
        assertSame(next, next.reviewNavigation(pending).state)
        assertSame(next, next.endReview(job.id, "request", 5))
        assertEquals("next", next.jobs.single().requestId)
    }

    @Test fun staleReviewDoesNotFollowReusedTokensOrReassignedWorkspaces() {
        for (replacement in listOf(pending.copy(reviewGeneration = pending.reviewGeneration + 1),
            pending.copy(requestId = "other"), pending.copy(reviewProjectId = "other"),
            pending.copy(projectId = "other"), pending.copy(windowId = "other"), pending.copy(startedAt = 20))) {
            val current = waiting.copy(jobs = listOf(replacement))
            val result = current.reviewNavigation(pending)
            assertEquals(ReviewFailure.Changed, result.failure)
            assertSame(current, result.state)
        }
    }

    @Test fun unavailableAndCurrentReviewsAreDistinguishedWithoutDeciding() {
        for (current in listOf(waiting.copy(windows = emptyList()), waiting.copy(jobs = emptyList()),
            waiting.copy(jobs = listOf(pending.copy(stopRequested = true))), waiting.endReview(job.id, "request", 5))) {
            val result = current.reviewNavigation(pending)
            assertEquals(ReviewFailure.Unavailable, result.failure)
            assertSame(current, result.state)
        }
        val result = waiting.reviewNavigation(pending)
        assertNull(result.failure)
        assertEquals(waiting.jobs, result.state.jobs)
        assertEquals(agent.id, result.state.activeId)
    }

    @Test fun changingWorkspaceOrClosingInvalidatesRoute() {
        for (owner in listOf(agent.copy(open = false), agent.copy(jobIds = emptyList()),
            agent.copy(ui = agent.ui + ("customProject" to "different")),
            agent.copy(ui = agent.ui + ("provider" to "Codex")))) {
            val changed = waiting.copy(windows = listOf(owner))
            assertSame(changed, changed.reviewNavigation(pending).state)
            val before = state.copy(windows = listOf(owner))
            assertSame(before, before.beginReview(job.id, "orbit", "request", 2))
        }
    }

    @Test fun completedJobCannotReopenFromAnOldQueueRowEvenWithResidualToken() {
        val finished = waiting.copy(jobs = listOf(pending.copy(state = OrionJobState.Finished)))
        assertSame(finished, finished.reviewNavigation(pending).state)
        assertTrue(finished.taskTimeline().isEmpty())
    }

    private val chat = agent.copy(ui = mapOf("provider" to "Codex", "view" to "chat",
        "min" to "1", "jobId" to "old", "agentBuild" to "source"))
    private val request = pending.copy(input = JobInput.AgentReview, reviewProjectId = null,
        details = mapOf("provider" to "Codex", "agentBuild" to "source"))
    private val review = ShellState(windows = listOf(chat), jobs = listOf(request))

    @Test fun chatOnlyReviewOpensExactProviderWindowWithoutResponding() {
        for (provider in com.legion.orion.rebuild.ui.Agent.entries) {
            val owner = chat.copy(ui = chat.ui + ("provider" to provider.name))
            val item = request.copy(details = request.details + ("provider" to provider.name))
            val current = review.copy(windows = listOf(owner), jobs = listOf(item))
            assertEquals(item, current.taskTimeline().single().single().job)
            val result = current.reviewNavigation(item)
            assertNull(result.failure)
            assertEquals(owner.ui - "jobId" - "min", result.state.activeWindow?.ui)
            assertEquals(current.jobs, result.state.jobs)
        }
    }

    @Test fun changedChatReviewAndInvalidOwnersCannotRedirect() {
        for (owner in listOf(chat.copy(projectId = "other"), chat.copy(open = false),
            chat.copy(ui = chat.ui + ("view" to "terminal")), chat.copy(ui = chat.ui + ("setup" to "true")),
            chat.copy(ui = chat.ui - "agentBuild"), chat.copy(ui = chat.ui + ("provider" to "Grok")))) {
            val current = review.copy(windows = listOf(owner))
            assertSame(current, current.reviewNavigation(request).state)
        }
        for (replacement in listOf(request.copy(reviewGeneration = 8), request.copy(details = request.details - "agentBuild"),
            request.copy(details = request.details + ("provider" to "Claude")), pending)) {
            val result = review.copy(jobs = listOf(replacement)).reviewNavigation(request)
            assertEquals(ReviewFailure.Changed, result.failure)
        }
        val conflict = review.copy(jobs = listOf(request, request.copy(id = "second")))
        assertSame(conflict, conflict.reviewNavigation(request).state)
    }

    @Test fun normalApprovalAndSettledChatDoNotEnterStandaloneReviewHistory() {
        for (item in listOf(request.copy(input = JobInput.Approval), request.copy(stopRequested = true),
            request.copy(requestId = null), request.copy(state = OrionJobState.Running, input = null))) {
            val current = review.copy(jobs = listOf(item))
            assertTrue(current.taskTimeline().isEmpty())
            assertSame(current, current.reviewNavigation(request).state)
        }
    }
}
