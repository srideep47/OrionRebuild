package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SessionRestartsTest {
    private val original = ShellJob("a", "w", "orbit", JobKind.Terminal, "Shell", "",
        OrionJobState.Interrupted, 1, 2, mapOf("shell" to "ubuntu", "terminalTab" to "first"))
    private fun child(id: String, parent: ShellJob = original) = parent.copy(id = id,
        state = OrionJobState.Running, details = parent.details + mapOf(RESTART_OF to parent.id, "terminalTab" to id))
    private fun shell(vararg jobs: ShellJob) = ShellState(windows = listOf(
        ShellWindow("w", WindowType.Terminal, "orbit", "Orbit", jobs.map { it.id })),
        jobs = jobs.reversed(), recoveryPending = true)
    private fun pending(state: ShellState) = state.jobs.filter { !it.seen && it.state == OrionJobState.Interrupted }.map { it.id }

    @Test fun onlyNewestAttemptAndIndependentTabsRemainPendingAfterTwoRestarts() {
        val other = original.copy(id = "independent", details = original.details + ("terminalTab" to "other"))
        val first = shell(original, other, child("b")).afterProcessRestart(3)
        assertEquals(listOf("b", "independent"), pending(first))
        val second = shell(*first.jobs.reversed().toTypedArray(), child("c", first.jobs.first())).afterProcessRestart(4)
        assertEquals(listOf("c", "independent"), pending(second))
        assertEquals(4, second.jobs.size)
        val dismissed = second.dismissInterrupted(second.jobs).afterProcessRestart(5)
        assertTrue(pending(dismissed).isEmpty())
        assertFalse(dismissed.recoveryPending)
    }

    @Test fun failedSiblingIsPreservedAndCannotStartAnotherCopy() {
        val failure = child("b").copy(state = OrionJobState.Failed)
        assertEquals(listOf("a"), pending(shell(original, failure).afterProcessRestart(4)))
        val attempt = child("c", failure)
        val live = shell(original, failure, attempt)
        val projects = listOf(Project("orbit", "Orbit", File("orbit")))
        assertNull(RestartReview.capture(original, live, projects).resolve(live, projects))
        assertTrue(SessionRestarts(live).busy(failure))
        val restored = live.afterProcessRestart(5)
        assertEquals(listOf("c"), pending(restored))
        assertEquals(failure, restored.jobs.single { it.id == failure.id })
    }

    @Test fun invalidReferencesCannotHideOtherJobs() {
        val b = child("b")
        for (bad in listOf(b.copy(projectId = "other"), b.copy(windowId = "different"),
            b.copy(kind = JobKind.Server), b.copy(details = b.details - "terminalTab"),
            b.copy(details = b.details + ("shell" to "android")),
            b.copy(details = b.details + (RESTART_OF to "missing")),
            b.copy(details = b.details + (RESTART_OF to "b")))) {
            assertEquals(listOf("b", "a"), pending(shell(original, bad).afterProcessRestart(5)))
        }
        val cycle = original.copy(details = original.details + (RESTART_OF to "b"))
        assertEquals(listOf("b", "a"), pending(shell(cycle, b).afterProcessRestart(5)))
        assertEquals(3, pending(shell(original, original, b).afterProcessRestart(5)).size)
        assertEquals(2, pending(shell(b, original).afterProcessRestart(5)).size)
    }

    @Test fun webAndPrimaryRecoveryRequireMatchingApplicationAndShell() {
        val primary = original.copy(details = mapOf("shell" to "android"))
        val web = original.copy(kind = JobKind.Server, details = mapOf(LINUX_APP_ID to "linux:demo"))
        for (source in listOf(primary, web)) {
            val next = source.copy(id = "b", state = OrionJobState.Running, details = source.details + (RESTART_OF to source.id))
            assertEquals(listOf("b"), pending(shell(source, next).afterProcessRestart(5)))
            val other = next.copy(details = next.details + (LINUX_APP_ID to "linux:other"))
            assertEquals(listOf("b", "a"), pending(shell(source, other).afterProcessRestart(5)))
        }
    }
}
