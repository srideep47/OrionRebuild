package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class JobCountsTest {
    private val job = ShellJob("private", "private", "private", JobKind.Agent, "private",
        "private", OrionJobState.Running, 1, 1, requestId = "private")

    @Test fun waitingAndStoppingNeverOverlap() {
        val pending = job.copy(state = OrionJobState.NeedsYou)
        val rows = listOf(job, pending, pending.copy(stopRequested = true))
        assertEquals("Running jobs. 3 of 4 match. 1 running, 1 waiting for input. 1 stopping.",
            WorkspaceJobFilter.Running.spokenCounts(rows, 4))
    }

    @Test fun onlyMatchedFailuresContribute() {
        val failed = job.copy(state = OrionJobState.Failed)
        assertEquals("Failed jobs. 2 of 7 match. 1 new, 1 reviewed.",
            WorkspaceJobFilter.Failed.spokenCounts(listOf(failed, failed.copy(seen = true)), 7))
    }

    @Test fun emptyAndUnmatchedAreDistinctAcrossFilters() {
        for (filter in WorkspaceJobFilter.entries) {
            assertEquals(filter.empty, filter.spokenCounts(emptyList(), 0))
            assertEquals(filter.title + ". No matches out of 12.", filter.spokenCounts(emptyList(), 12))
        }
    }

    @Test fun interruptionsOnlyReportCounts() {
        assertEquals("Interrupted jobs. 1 total. Awaiting review.",
            WorkspaceJobFilter.Interrupted.spokenCounts(listOf(job.copy(state = OrionJobState.Interrupted)), 1))
    }
}
