package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.ui.awaitDisplaySocket
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionRecoveryTest {
    private val projects = listOf(Project("orbit", "Orbit", File("orbit")))
    private val primary = ShellJob("shell", "w", "orbit", JobKind.Terminal, "Orbit", "",
        OrionJobState.Interrupted, 1, 2, mapOf("shell" to "ubuntu"))
    private val tab = primary.copy(id = "tab", details = primary.details + ("terminalTab" to "old"))
    private val owner = ShellWindow("w", WindowType.Terminal, "orbit", "Orbit", listOf(primary.id, tab.id))
    private val state = ShellState(listOf(owner), listOf(primary, tab), recoveryPending = true)
    private fun child(job: ShellJob) = job.copy(id = job.id + "-new", state = OrionJobState.Running,
        details = job.details + (RESTART_OF to job.id))
    private fun ShellState.add(job: ShellJob) = copy(jobs = listOf(job) + jobs,
        windows = windows.map { it.copy(jobIds = it.jobIds + job.id) })

    @Test fun tabAndPrimaryCanStartTogetherButCannotAcknowledgeEachOther() {
        val p = RestartReview.capture(primary, state, projects)
        val t = RestartReview.capture(tab, state, projects)
        val extra = child(tab)
        val main = child(primary)
        val first = state.add(extra)
        assertNotNull(p.resolve(first, projects))
        assertNull(t.resolve(first, projects))
        for (live in listOf(first.add(main), state.add(main).add(extra))) {
            assertTrue(p.sessionReady(live, projects, main.id))
            assertTrue(t.sessionReady(live, projects, extra.id))
            assertFalse(p.sessionReady(live, projects, extra.id))
            assertFalse(t.sessionReady(live, projects, main.id))
            assertNull(p.resolve(live, projects))
        }
    }

    @Test fun failedPreparationAllowsRetryAndRejectsLateDelivery() {
        val request = RestartReview.capture(primary, state, projects)
        val failed = child(primary).copy(state = OrionJobState.Failed)
        val after = state.add(failed)
        assertFalse(request.sessionReady(after, projects, failed.id))
        val retry = RestartReview.capture(primary, after, projects)
        assertNotNull(retry.resolve(after, projects))
        val fresh = child(primary).copy(id = "retry")
        val live = after.add(fresh)
        assertFalse(request.sessionReady(live, projects, failed.id))
        assertTrue(retry.sessionReady(live, projects, fresh.id))
        assertFalse(retry.sessionReady(live.dismissInterrupted(listOf(primary)), projects, fresh.id))
    }

    @Test fun launcherRequiresExactOwnerApplicationAndChild() {
        val server = primary.copy(kind = JobKind.Server, details = mapOf(LINUX_APP_ID to "linux:orbit"))
        val preview = owner.copy(type = WindowType.Preview, ui = server.details)
        val before = ShellState(listOf(preview), listOf(server))
        val request = RestartReview.capture(server, before, projects)
        val good = child(server)
        assertTrue(request.sessionReady(before.add(good), projects, good.id))
        for (bad in listOf(good.copy(stopRequested = true), good.copy(windowId = "other"),
            good.copy(details = good.details + (LINUX_APP_ID to "other")),
            good.copy(details = good.details - RESTART_OF))) {
            assertFalse(request.sessionReady(before.add(bad), projects, bad.id))
        }
        val closed = before.copy(windows = listOf(preview.copy(open = false)))
        assertFalse(request.sessionReady(closed.add(good), projects, good.id))
    }

    @Test fun displayWaitRequiresLiveChildAfterSocketProbe() = runBlocking {
        var probes = 0
        assertTrue(awaitDisplaySocket({ true }, { ++probes == 3 }, 1000, 1))
        var running = true
        assertFalse(awaitDisplaySocket({ running }, { running = false; true }))
        assertFalse(awaitDisplaySocket({ true }, { false }, 20, 1))
        assertFalse(awaitDisplaySocket({ false }, { error("dead child") }))
    }
}
