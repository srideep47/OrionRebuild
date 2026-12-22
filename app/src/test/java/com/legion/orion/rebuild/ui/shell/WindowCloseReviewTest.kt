package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.ProjectState
import com.legion.orion.rebuild.ui.WorkspaceDocument
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.junit.Assert.*
import org.junit.Test

class WindowCloseReviewTest {
    private val chat = ShellWindow("a", WindowType.Agent, "project", "Claude",
        ui = mapOf(ASK_ORION to "1", "provider" to "Claude"))
    private val other = chat.copy(id = "b", title = "Claude 2")
    private val state = ShellState(windows = listOf(chat, other), activeId = "a")

    @Test fun closeCommandsArePlansWithoutSideEffects() {
        for (text in listOf("close window", "close", "close this window", "close active window", "Orion, please close this window.")) {
            val plan = planAssistantCommand(text, {}, { false }, {}, {}, {}, {}, {}, {}, {})
            assertSame(AssistantCommandPlan.CloseFocused, plan)
        }
        fun parse(text: String) = planAssistantCommand(text, {}, { false }, {}, {}, {}, {}, {}, {}, {})
        assertSame(AssistantCommandPlan.UndoClose, parse("Undo close."))
        assertTrue(parse("close this window and delete its project") is AssistantCommandPlan.DelegateAgent)
        assertNull(state.copy(activeId = null).reviewClose())
    }

    @Test fun onlyOriginalRetainedWindowCanBeReopened() {
        val closed = state.closeReviewed(state.reviewClose()!!)
        val archived = closed.windows.single { it.id == "a" }
        val receipt = CloseReceipt(archived)
        assertFalse(archived.open)
        val restored = closed.undoReviewedClose(receipt)
        assertEquals(chat, restored.activeWindow)
        assertEquals(2, restored.windows.size)
        assertSame(restored, restored.undoReviewedClose(receipt))
        val replacement = closed.copy(windows = listOf(archived.copy(), other))
        assertSame(replacement, replacement.undoReviewedClose(receipt))
        val evicted = closed.copy(windows = listOf(other))
        assertSame(evicted, evicted.undoReviewedClose(receipt))
    }

    @Test fun ordinaryWindowsCannotBeRecreatedAndHiddenWindowsStayHidden() {
        val before = ShellState(windows = listOf(chat.copy(ui = emptyMap()),
            other.copy(ui = mapOf("min" to "1"))), activeId = "a")
        val after = before.closeReviewed(before.reviewClose()!!)
        assertNull(after.activeId)
        assertEquals("b", after.windows.single().id)
        assertSame(after, after.undoReviewedClose(CloseReceipt(null)))
    }

    @Test fun staleReviewsNeverCloseAChangedTargetOrJob() {
        val job = ShellJob("j", "a", "project", JobKind.Agent, "Test", "", OrionJobState.Running, 0, 1)
        val original = state.copy(jobs = listOf(job))
        val review = original.reviewClose()!!
        for (changed in listOf(original.focusWindow("b", false), original.focusWindow("a", false),
            original.updateWindow("a") { it.copy(projectId = "other") },
            original.copy(jobs = listOf(job.copy(state = OrionJobState.NeedsYou))), state)) {
            assertSame(changed, changed.closeReviewed(review))
        }
    }

    @Test fun closeExpiresWhenAnApprovalIsReplacedOrTheSameJobStartsStopping() {
        val waiting = ShellJob("j", "a", "project", JobKind.Agent, "Test", "prompt",
            OrionJobState.NeedsYou, 1, 2, requestId = "first", reviewGeneration = 1)
        val initial = state.copy(jobs = listOf(waiting))
        val review = initial.reviewClose()!!
        for (job in listOf(waiting.copy(requestId = "second"), waiting.copy(reviewGeneration = 2),
            waiting.copy(stopRequested = true), waiting.copy(startedAt = 3))) {
            val changed = initial.copy(jobs = listOf(job))
            assertSame(changed, changed.closeReviewed(review))
        }
        assertEquals(review, initial.copy(jobs = listOf(waiting.copy(updatedAt = 4))).reviewClose())
    }

    @Test fun closingSplitDoesNotRestoreStaleGroupOrRestartWork() {
        val job = ShellJob("j", "a", "project", JobKind.Agent, "Test", "", OrionJobState.Interrupted, 0, 1)
        val before = state.copy(jobs = listOf(job), windows = state.windows.map {
            it.copy(ui = it.ui + ("group" to "pair"))
        })
        val review = before.reviewClose()!!
        assertEquals(setOf("b"), review.partners)
        val closed = before.closeReviewed(review)
        val restored = closed.undoReviewedClose(CloseReceipt(closed.windows.first()))
        assertEquals(before.jobs, restored.jobs)
        assertTrue(restored.windows.all { it.ui["group"].isNullOrEmpty() })
        assertEquals("a", restored.activeId)
    }

    @Test fun dirtyBackgroundTabsAreAlsoProtected() {
        val clean = WorkspaceDocument("first.txt", "saved")
        val dirty = clean.copy(relativePath = "second.txt", text = "edited")
        assertFalse(ProjectState(document = clean).hasUnsavedDocuments())
        assertTrue(ProjectState(document = dirty).hasUnsavedDocuments())
        assertTrue(ProjectState(document = clean, openDocuments = listOf(clean, dirty)).hasUnsavedDocuments())
    }
}
