package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class JobAlertTest {
    private val window = ShellWindow("chat", WindowType.Agent, "project", "Test", jobIds = listOf("job"))
    private val job = ShellJob("job", "chat", "project", JobKind.Agent, "Test", "private prompt",
        OrionJobState.NeedsYou, 1, 2, mapOf("provider" to "Codex"), input = JobInput.AgentReview,
        requestId = "private-token", reviewGeneration = 1)
    private val shell = ShellState(windows = listOf(window), jobs = listOf(job))
    private val alert = requireNotNull(job.alertIdentity())

    @Test fun onlyRequestIdentityAffectsPendingTag() {
        assertEquals(job, shell.alertTarget(alert))
        assertEquals(alert, job.copy(summary = "updated", seen = true, updatedAt = 3).alertIdentity())
        assertFalse(alert.toString().contains("private"))
        for (changed in listOf(job.copy(requestId = "next"), job.copy(reviewGeneration = 2),
            job.copy(windowId = "other"), job.copy(startedAt = 3), job.copy(projectId = null),
            job.copy(input = JobInput.Approval), job.copy(details = job.details + ("agentBuild" to "source")),
            job.copy(details = mapOf("provider" to "Claude")), job.copy(stopRequested = true),
            job.copy(requestId = null), job.copy(state = OrionJobState.Failed))) {
            assertNull(shell.copy(jobs = listOf(changed)).alertTarget(alert))
        }
    }

    @Test fun legacyJobOnlyTapsCanOnlyOpenFailures() {
        val legacy = JobAlert(job.id, null)
        for (state in OrionJobState.entries) {
            val item = job.copy(state = state)
            assertEquals(if (state == OrionJobState.Failed) item else null,
                shell.copy(jobs = listOf(item)).alertTarget(legacy))
        }
    }

    @Test fun allRequestKindsExpireWithOwnerOrRequest() {
        for (input in JobInput.entries) {
            val item = if (input == JobInput.Review) job.copy(input = input, reviewProjectId = "Orbit",
                details = mapOf("provider" to "Orion")) else job.copy(input = input)
            val target = requireNotNull(item.alertIdentity())
            val current = shell.copy(jobs = listOf(item))
            assertEquals(item, current.alertTarget(target))
            assertNull(current.copy(jobs = listOf(item, item)).alertTarget(target))
            assertNull(current.copy(windows = listOf(window.copy(open = false))).alertTarget(target))
            assertNull(current.copy(windows = listOf(window.copy(jobIds = emptyList()))).alertTarget(target))
            assertNull(current.copy(jobs = listOf(item.copy(reviewProjectId = "moved"))).alertTarget(target))
        }
    }
}
