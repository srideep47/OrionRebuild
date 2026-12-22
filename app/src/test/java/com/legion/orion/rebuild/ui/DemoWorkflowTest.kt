package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DemoWorkflowTest {
    private val project = Project("demo", "Orbit", File("demo"))

    @Test fun missingResumeAndCancelledReviewNeverCreateFiles() = runBlocking {
        val state = MutableStateFlow(WorkspaceUiState())
        val flow = DemoWorkflow(this, state, { "missing" }, { error("creation") }, { error("tests") })
        flow.review(DemoRequest.Resume)
        val missing = state.value.demo!!
        flow.start(missing)
        assertTrue(missing.message.contains("No previous"))
        flow.cancel()
        flow.review(DemoRequest.Create)
        val stale = state.value.demo!!
        flow.cancel()
        flow.start(stale)
        yield()
        assertNull(state.value.demo)
    }

    @Test fun stopDuringCreationKeepsTheProjectAndSkipsTestsUntilResume() = runBlocking {
        val state = MutableStateFlow(WorkspaceUiState())
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var creates = 0
        var tests = 0
        val flow = DemoWorkflow(this, state, { project.id }, {
            creates++
            entered.complete(Unit)
            release.await()
            state.value = state.value.copy(projects = listOf(project))
            project
        }, { tests++; "verified" })
        flow.review(DemoRequest.Create)
        val review = state.value.demo!!
        flow.start(review)
        flow.start(review)
        withTimeout(3000) { entered.await() }
        flow.cancel()
        release.complete(Unit)
        withTimeout(3000) { while (state.value.demo!!.running) yield() }
        assertEquals(1, creates)
        assertFalse(state.value.creating)
        assertEquals(0, tests)
        assertSame(project, state.value.demo!!.project)
        flow.cancel()
        flow.review(DemoRequest.Resume)
        flow.start(state.value.demo!!)
        yield()
        assertEquals(1, creates)
        assertEquals(1, tests)
        assertEquals("verified", state.value.demo!!.digest)
    }

    @Test fun previewReviewUsesTheRequestedProjectAndPreservesAPendingReview() = runBlocking {
        val recent = project.copy(id = "latest")
        val state = MutableStateFlow(WorkspaceUiState(projects = listOf(project, recent)))
        val flow = DemoWorkflow(this, state, { recent.id }, { error("unexpected creation") }, { it.id })
        flow.review(DemoRequest.Resume, project.id)
        val pending = state.value.demo!!
        assertSame(project, pending.project)
        flow.review(DemoRequest.Resume)
        assertSame(pending, state.value.demo)
        flow.start(pending)
        yield()
        assertEquals(project.id, state.value.demo!!.digest)
        flow.cancel()
        flow.review(DemoRequest.Resume, "deleted")
        assertNull(state.value.demo!!.project)
        flow.cancel()
        flow.review(DemoRequest.Resume)
        assertSame(recent, state.value.demo!!.project)
    }

    @Test fun cancellingInFlightTestsRetainsTheProjectAndNeverPublishesAPass() = runBlocking {
        val state = MutableStateFlow(WorkspaceUiState(projects = listOf(project)))
        val entered = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val flow = DemoWorkflow(this, state, { project.id }, { error("unexpected creation") }, {
            entered.complete(Unit)
            try { awaitCancellation() } finally { finished.complete(Unit) }
        })
        flow.review(DemoRequest.Resume)
        flow.start(state.value.demo!!)
        withTimeout(3000) { entered.await() }
        flow.cancel()
        withTimeout(3000) { finished.await() }
        assertFalse(state.value.demo!!.running)
        assertSame(project, state.value.demo!!.project)
        assertNull(state.value.demo!!.digest)
    }

    @Test fun failedChecksCanRetryWithoutAnotherProject() = runBlocking {
        val state = MutableStateFlow(WorkspaceUiState())
        var creates = 0
        var attempts = 0
        val flow = DemoWorkflow(this, state, { null }, { creates++; project }, {
            if (attempts++ == 0) error("Counter failed")
            "verified"
        })
        flow.review(DemoRequest.Create)
        flow.start(state.value.demo!!)
        yield()
        assertEquals("Counter failed", state.value.demo!!.message)
        assertNull(state.value.demo!!.digest)
        flow.start(state.value.demo!!)
        yield()
        assertEquals("verified", state.value.demo!!.digest)
        assertEquals(1, creates)
    }
}
