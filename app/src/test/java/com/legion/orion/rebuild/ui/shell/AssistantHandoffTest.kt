package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.AgentText
import com.legion.orion.rebuild.ui.ChatNotice
import com.legion.orion.rebuild.ui.UserMessage
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class AssistantHandoffTest {
    private val original = ShellWindow("source", WindowType.Agent, "project", "Claude",
        ui = mapOf("provider" to "Claude", ASSISTANT_ORIGIN to "1", "jobId" to "job",
            "session" to "private", "mode" to "max"))

    @Test fun failedSaveRetainsEditedTextAndLateReceiptCannotConsumeRetry() {
        val request = HandoffRequest(original, DraftEndpoint("local", "model", 1L))
        val originalText = HandoffText("edited summary")
        request.update(originalText)
        lateinit var first: (String?) -> Unit
        assertTrue(request.stage("Codex") { first = it; true })
        assertTrue(request.saving)
        assertFalse(request.stage("Codex") { error("duplicate") })
        request.update(HandoffText("late input"))
        assertSame(originalText, request.editor)
        first(null)
        assertFalse(request.saving)
        assertTrue(request.saveFailed)
        assertSame(originalText, request.editor)
        lateinit var retry: (String?) -> Unit
        assertTrue(request.stage("Codex") { retry = it; true })
        first("old-window")
        assertTrue(request.saving)
        assertNull(request.saved)
        retry("new-window")
        retry(null)
        assertEquals(SavedHandoff("Codex", "new-window"), request.saved)
        assertFalse(request.saveFailed)
        assertEquals("", request.editor.value)
        assertFalse(request.stage("Codex") { error("duplicate success") })
    }

    @Test fun handoffRecreationRetainsInFlightReviewAndRejectsReplacement() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("separate prompt"))
        val config = DraftEndpoint("local", "model", 1L)
        drafts.beginHandoff(original, config)
        val request = requireNotNull(drafts.handoff)
        request.update(HandoffText("private edits"))
        lateinit var confirm: (String?) -> Unit
        assertTrue(request.stage("Orion") { confirm = it; true })
        drafts.endHandoff(request)
        drafts.renewHandoff(request, config.copy(revision = 2))
        drafts.beginHandoff(original, config)
        assertSame(request, drafts.handoff)
        confirm(null)
        assertEquals("private edits", request.editor.value)
        assertEquals("separate prompt", drafts.restorableText())
        assertFalse(request.current("Orion", config.copy(revision = 2)))
        drafts.endHandoff(request)
        assertEquals("", request.editor.value)
        assertFalse(request.stage("Codex") { error("cancelled") })
    }

    @Test fun rejectedHandoffNeverLeavesSaveGateLocked() {
        val request = HandoffRequest(original, DraftEndpoint("local", "model", 1L))
        assertFalse(request.stage("Codex") { error("empty") })
        request.update(HandoffText("edited"))
        assertFalse(request.stage("Claude") { error("same provider") })
        assertFalse(request.stage("Codex") { false })
        assertThrows(IllegalStateException::class.java) { request.stage("Codex") { error("rejected") } }
        assertFalse(request.saving)
        assertEquals("edited", request.editor.value)
    }

    @Test fun onlyLocalTaskIdentityFollowsMultipleHandoffs() {
        val copied = handoffUi(original, "Codex")
        assertEquals(mapOf("provider" to "Codex", ASSISTANT_ORIGIN to "1", "assistantTask" to "source"), copied)
        val next = original.copy(id = "next", ui = copied)
        val final = next.copy(id = "last", ui = handoffUi(next, "Orion"))
        assertEquals(original.assistantTaskId, final.assistantTaskId)
        assertTrue(runCatching { handoffUi(original, "Claude") }.isFailure)
        assertTrue(runCatching { handoffUi(original, "unknown") }.isFailure)
    }

    @Test fun reviewedProjectHandoffKeepsOnlyTheChosenWorkspaceAndLink() {
        val project = com.legion.orion.rebuild.workspace.Project("project", "Orbit", java.io.File("qa"))
        val cli = handoffUi(original, "Codex", project)
        assertEquals(handoffUi(original, "Codex") + ("view" to "chat"), cli)
        val custom = handoffUi(original, "Orion", project)
        assertEquals(handoffUi(original, "Orion") + ("customProject" to "project"), custom)
        assertThrows(IllegalArgumentException::class.java) {
            handoffUi(original, "Codex", project.copy(id = "different"))
        }
        val drive = com.legion.orion.rebuild.workspace.DRIVE_ID
        assertThrows(IllegalArgumentException::class.java) {
            handoffUi(original.copy(projectId = drive), "Orion", project.copy(id = drive))
        }
    }

    @Test fun linksExcludeUnrelatedOrInvalidChats() {
        val copied = original.copy(id = "child", ui = handoffUi(original, "Codex"))
        val state = com.legion.orion.rebuild.shell.ShellState(windows = listOf(original, copied,
            original.copy(id = "other"), copied.copy(id = "bad", ui = copied.ui - "provider"),
            copied.copy(id = "plain", ui = copied.ui - ASSISTANT_ORIGIN),
            copied.copy(id = "closed", open = false, jobIds = emptyList())))
        assertEquals(listOf(original, copied), state.linkedChats(original.id))
    }

    @Test fun excerptExcludesThoughtsQueuedRequestsAndToolNotices() {
        val items = listOf(UserMessage("1", "prior"), AgentText("2", "prior reply", false),
            UserMessage("3", "current"), AgentText("4", "private", true),
            ChatNotice("5", "log", false), AgentText("6", "visible", false),
            UserMessage("7", "unsent", true), AgentText("8", "private", true))
        assertEquals("Request\ncurrent\n\nLast reply\nvisible", lastExchange(items)?.full)
    }

    @Test fun noNewAnswerNeverBorrowsPreviousReply() {
        assertNull(lastExchange(listOf(AgentText("1", "orphan", false))))
        assertNull(lastExchange(listOf(UserMessage("1", "queued", true))))
        assertEquals("task", lastExchange(listOf(AgentText("1", "prior", false), UserMessage("2", "task")))?.full)
    }

    @Test fun customHistoryRequiresAnExactWindowProjectAndModel() {
        val project = com.legion.orion.rebuild.workspace.Project("orbit", "Orbit", java.io.File("orbit"))
        val source = original.copy(ui = original.ui + mapOf("provider" to "Orion", "customProject" to project.id))
        val shell = com.legion.orion.rebuild.shell.ShellState(windows = listOf(source))
        val endpoint = DraftEndpoint("local", "Alpha", 1)
        val request = HandoffRequest(source, endpoint)
        val catalog = listOf(project)
        assertEquals(com.legion.orion.rebuild.ui.customSessionKey(source.id, "local", "Alpha", project.id),
            request.historyKey(shell, catalog, project, endpoint))
        assertFalse(request.canReadSource(null))
        assertFalse(HandoffRequest(source, endpoint.copy(model = "")).canReadSource(project))
        assertTrue(request.canReadSource(project))
        assertNull(request.historyKey(shell, emptyList(), null, endpoint))
        assertNull(request.historyKey(shell, emptyList(), project, endpoint))
        assertNull(request.historyKey(shell, catalog, project, endpoint.copy(model = "Beta")))
        assertNull(request.historyKey(shell, catalog, project, endpoint.copy(revision = 2)))
        val changed = source.copy(ui = source.ui - "customProject")
        val moved = shell.copy(windows = listOf(changed))
        assertNull(request.historyKey(moved, catalog, project, endpoint))
        assertNotNull(HandoffRequest(changed, endpoint).historyKey(moved, emptyList(), null, endpoint))
    }

    @Test fun completedCustomExcerptSkipsInterruptedQuestionsAndPrivateItems() {
        val items = listOf(UserMessage("1", "question"), ChatNotice("2", "tool log", false),
            AgentText("3", "answer", false), AgentText("4", "private", true),
            UserMessage("5", "interrupted"), AgentText("6", "private", true))
        assertEquals("Request\nquestion\n\nLast reply\nanswer", completedExchange(items)?.full)
        assertNull(completedExchange(items.takeLast(2)))
        assertNull(completedExchange(listOf(UserMessage("1", "unsent", true), AgentText("2", "orphan", false))))
    }

    @Test fun noHistoryIsExposedWhenTheSourceChangesDuringRead() = runBlocking {
        var key: String? = "original"
        val failed = runCatching {
            readHandoffHistory({ key }, { false }) { key = "replacement"; listOf(UserMessage("1", "secret")) }
        }
        assertTrue(failed.exceptionOrNull() is HandoffSourceChanged)
        assertNull(readHandoffHistory({ key }, { true }) { error("must not read") })
        var working = false
        assertNull(readHandoffHistory({ key }, { working }) { working = true; emptyList() })
    }

    @Test fun longHandoffCanSwitchPartsWithoutParsingOrTruncation() {
        val question = "Check this\n\nLast reply\nembedded heading"
        val answer = "x".repeat(12_000)
        val exchange = HandoffExchange(question, answer)
        val all = HandoffText(exchange.full, exchange)
        assertFalse(all.canStage)
        val onlyAnswer = all.choose(all, HandoffPart.Answer)
        assertEquals(answer, onlyAnswer.value)
        assertTrue(onlyAnswer.canStage)
        val onlyQuestion = onlyAnswer.choose(onlyAnswer, HandoffPart.Question)
        assertEquals(question, onlyQuestion.value)
        assertEquals(exchange.full, onlyQuestion.choose(onlyQuestion, HandoffPart.Both).value)
        assertFalse(HandoffText(answer + "x").canStage)
        assertFalse(HandoffText("  ").canStage)
    }

    @Test fun lateChoiceCannotReplaceAnEditOrAnotherSelection() {
        val exchange = HandoffExchange("question", "answer")
        val all = HandoffText(exchange.full, exchange)
        val answer = all.choose(all, HandoffPart.Answer)
        assertSame(answer, answer.choose(all, HandoffPart.Question))
        val edit = HandoffText(answer.value + " edited")
        assertSame(edit, edit.choose(answer, HandoffPart.Both))
        assertSame(edit, edit.choose(edit, HandoffPart.Question))
    }

    @Test fun dismissedHandoffReleasesTextAndCannotReviveOrCloseAnotherReview() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("typed"))
        val endpoint = DraftEndpoint("localhost", "model", 1)
        drafts.beginHandoff(original, endpoint)
        val first = requireNotNull(drafts.handoff)
        val exchange = HandoffExchange("question", "answer")
        first.update(HandoffText(exchange.full, exchange))
        drafts.endHandoff(first)
        first.update(HandoffText("late result"))
        assertEquals("", first.editor.value)
        assertNull(first.editor.exchange)
        assertNull(drafts.handoff)
        drafts.beginHandoff(original, endpoint)
        val next = drafts.handoff
        drafts.endHandoff(first)
        drafts.renewHandoff(first, endpoint)
        assertSame(next, drafts.handoff)
        assertEquals("typed", drafts.current.value)
    }

    @Test fun renewingAConnectionRetainsEditsOnlyForTheActiveHandoff() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf(""))
        val endpoint = DraftEndpoint("localhost", "model", 1)
        drafts.beginHandoff(original, endpoint)
        val previous = requireNotNull(drafts.handoff)
        previous.update(HandoffText("edited"))
        drafts.renewHandoff(previous, endpoint.copy(revision = 2))
        val renewed = requireNotNull(drafts.handoff)
        assertNotSame(previous, renewed)
        assertEquals("edited", renewed.editor.value)
        assertEquals(2L, renewed.reviewed.revision)
        assertEquals("", previous.editor.value)
        drafts.beginHandoff(original.copy(id = "other"), endpoint)
        assertEquals("", renewed.editor.value)
        assertEquals("", drafts.handoff?.editor?.value)
    }
}
