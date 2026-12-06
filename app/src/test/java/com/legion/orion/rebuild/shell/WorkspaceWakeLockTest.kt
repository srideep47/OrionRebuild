package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceWakeLockTest {
    @Test fun openEndedSessionsNeedExplicitOptIn() {
        val terminal = job(JobKind.Terminal)
        val agentTerminal = job(JobKind.Agent).copy(details = mapOf(AGENT_TERMINAL to "true"))
        val state = ShellState(jobs = listOf(terminal, agentTerminal, job(JobKind.Vm)))
        assertFalse(state.requiresWakeLock)
        assertTrue(state.copy(keepSessionsAwake = true).requiresWakeLock)
        assertFalse(state.copy(keepSessionsAwake = true, keepCpuAwake = false).requiresWakeLock)
    }

    @Test fun finiteWorkKeepsCpuAwakeUntilItFinishesOrWaitsForInput() {
        for (kind in listOf(JobKind.Build, JobKind.Agent, JobKind.Package, JobKind.Task)) {
            val running = job(kind)
            assertTrue(ShellState(jobs = listOf(running)).requiresWakeLock)
            for (state in listOf(OrionJobState.NeedsYou, OrionJobState.Finished)) {
                assertFalse(ShellState(jobs = listOf(running.copy(state = state))).requiresWakeLock)
            }
        }
    }

    private fun job(kind: JobKind) = ShellJob("job", "window", "project", kind, kind.name, "", OrionJobState.Running, 0, 0)
}
