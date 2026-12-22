package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class AssistantProjectsTest {
    private val one = Project("1", "Orbit", File("test/one"))
    private val two = Project("2", "Orbit", File("test/two"))
    private val catalog = listOf(one, two)
    private val editor = ShellWindow("e", WindowType.Editor, one.id, "Editor",
        ui = mapOf("group" to "g", "mode" to "left", "min" to "1"))
    private val preview = ShellWindow("p", WindowType.Preview, one.id, "Preview",
        ui = mapOf("group" to "g", "mode" to "right", "min" to "1", "testedDemoSha256" to "demo"))
    private val files = ShellWindow("f", WindowType.Files, two.id, "Files")
    private val state = ShellState(windows = listOf(files, editor, preview), activeId = files.id)

    @Test fun shortcutsCannotConsumeUnsentTextEvenWhenItMatchesTheCommand() {
        assertEquals("draft", remainingQuery("draft", "List projects", true))
        assertEquals("List projects", remainingQuery("List projects", "List projects", true))
        assertEquals("new text", remainingQuery("new text", "previous", false))
        assertEquals("", remainingQuery("List projects", "List projects", false))
    }

    @Test fun draftBindsExactWorkspaceProviderAndUnmodifiedPrompt() {
        val draft = ProjectDraft(one, "Claude", "Claude Code", "  my draft  ")
        assertTrue(draft.isCurrent(catalog, "Claude", "Claude Code", draft.text))
        assertFalse(draft.isCurrent(listOf(two), "Claude", "Claude Code", draft.text))
        assertFalse(draft.isCurrent(listOf(one.copy(root = File("elsewhere"))), "Claude", "Claude Code", draft.text))
        assertFalse(draft.isCurrent(catalog, "Codex", "Claude Code", draft.text))
        assertFalse(draft.isCurrent(catalog, "Claude", "Claude Code", "edited"))
        assertEquals(mapOf("provider" to "Claude", ASSISTANT_ORIGIN to "1", "view" to "chat"), draft.windowUi())
        val custom = draft.copy(provider = "Orion")
        assertEquals(one.id, custom.windowUi()["customProject"])
        assertFalse(custom.windowUi().containsValue(draft.text))
        assertFalse(custom.isCurrent(catalog, "Orion", "Other model", draft.text))
    }

    @Test fun duplicateFolderLabelsAndEmptyProjectsRemainDistinct() {
        val a = Project("dir:one/test", "test", File("one/test"))
        val b = Project("dir:two/test", "test", File("two/test"))
        val empty = state.projectDestinations(listOf(a,b))
        assertEquals(2, empty.count { it.matches("test") })
        assertEquals(b, empty.single { it.matches(b.id) }.project)
        assertNull(empty.last().window)
        assertTrue(empty.last().currentIn(state, listOf(a,b)))
        val changed = state.copy(windows = state.windows + files.copy(id = "new", projectId = b.id))
        assertFalse(empty.last().currentIn(changed, listOf(a,b)))
    }

    @Test fun draftSelectionUsesOriginalProviderAndConnectionAfterRotation() {
        val initial = DraftEndpoint("https://example.invalid", "model", 5L)
        val picker = ProjectPicker(state.projectDestinations(catalog),
            prompt = ProjectPrompt("Orion", "Local", "prompt", initial))
        val draft = picker.prompt!!.draft(one)
        assertTrue(draft.isCurrent(catalog, "Orion", "Local", "prompt", initial))
        assertFalse(draft.isCurrent(catalog, "Orion", "Local", "prompt", initial.copy(revision = 6L)))
        assertFalse(draft.isCurrent(catalog, "Claude", "Claude Code", "prompt"))
    }

    private fun AssistantDrafts.testStage(target: DraftDestination): (Boolean) -> Unit {
        lateinit var receipt: (Boolean) -> Unit
        assertTrue(tryStage(target) { receipt = it; true })
        return receipt
    }

    @Test fun failedReceiptFindsOnlyTheBoundWindowAndScope() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("task"))
        val original = DraftDestination("Claude", "previous", "", "")
        val actual = original.copy(window = "failed", project = "workspace")
        lateinit var receipt: StageReceipt
        assertTrue(drafts.tryStage(original) { receipt = it.bind(actual); true })
        assertThrows(IllegalStateException::class.java) { receipt.bind(original) }
        receipt(false)
        assertEquals(actual, drafts.failedDestination)
        val window = com.legion.orion.rebuild.shell.ShellWindow("failed",
            com.legion.orion.rebuild.shell.WindowType.Agent, "workspace", "Same title",
            ui = mapOf(ASSISTANT_ORIGIN to "1", "provider" to "Claude"))
        val shell = com.legion.orion.rebuild.shell.ShellState(windows = listOf(window.copy(id = "previous"), window))
        assertEquals(window, actual.recoveryWindow(shell))
        assertNull(actual.copy(provider = "Codex").recoveryWindow(shell))
        assertNull(actual.copy(project = "changed").recoveryWindow(shell))
        assertNull(actual.copy(agentBuild = "source").recoveryWindow(shell))
        assertNull(actual.recoveryWindow(shell.copy(windows = shell.windows.take(1))))
        drafts.edit(drafts.current, "new", original)
        assertNull(drafts.failedDestination)
    }

    @Test fun rejectedStageReleasesTheGateAndNeverClearsText() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("task"))
        val target = DraftDestination("Claude", null, "", "")
        assertFalse(drafts.tryStage(target) { false })
        assertFalse(drafts.unconfirmed)
        assertFalse(drafts.staging)
        assertThrows(IllegalStateException::class.java) { drafts.tryStage(target) { error("failed") } }
        assertFalse(drafts.staging)
        assertEquals("task", drafts.current.value)
    }

    @Test fun onlyTheSameUnchangedComposerCanBeClearedAfterSaving() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("task"))
        val target = DraftDestination("Claude", null, "", "")
        val failed = drafts.testStage(target)
        failed(false)
        failed(true)
        assertTrue(drafts.unconfirmed)
        assertEquals("task", drafts.current.value)
        val stale = drafts.testStage(target)
        drafts.edit(drafts.current, "changed", target)
        drafts.edit(drafts.current, "task", target)
        stale(true)
        assertFalse(drafts.unconfirmed)
        assertEquals("task", drafts.current.value)
        val old = drafts.testStage(target)
        assertTrue(drafts.staging)
        assertFalse(drafts.tryStage(target) { error("duplicate window") })
        old(false)
        val latest = drafts.testStage(target)
        old(true)
        assertEquals("task", drafts.current.value)
        latest(true)
        assertFalse(drafts.unconfirmed)
        assertEquals("", drafts.current.value)
    }

    @Test fun failedVoiceStageKeepsBothEditorsAndDoesNotSaveSpeech() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("typed"))
        val target = DraftDestination("Claude", null, "", "")
        val choice = drafts.review("voice", target, null) { true } as VoiceDecision.Choice
        drafts.review("voice", target, choice) { true }
        drafts.testStage(target)(false)
        assertTrue(drafts.unconfirmed)
        drafts.switch()
        assertFalse(drafts.unconfirmed)
        drafts.switch()
        assertTrue(drafts.unconfirmed)
        assertEquals("voice", drafts.current.value)
        assertEquals("typed", drafts.restorableText())
        val late = drafts.testStage(target)
        drafts.switch()
        drafts.switch()
        late(true)
        assertEquals("voice", drafts.current.value)
    }

    @Test fun lateReviewCannotConsumeNewIdenticalReviewOrRetypedDraft() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("task"))
        val old = ProjectDraft(one, "Claude", "Claude Code", "task")
        val latest = old.copy()
        drafts.projectReview = latest
        assertFalse(drafts.takeProjectReview(old))
        assertTrue(drafts.takeProjectReview(latest))
        assertFalse(drafts.takeProjectReview(latest))
        drafts.projectReview = old
        val target = DraftDestination("Claude", null, "", "")
        drafts.edit(drafts.current, "changed", target)
        drafts.edit(drafts.current, "task", target)
        assertFalse(drafts.takeProjectReview(old))
    }

    @Test fun lateOrRepeatedImeCompletionCannotBecomeProjectNavigation() {
        val choices = state.projectDestinations(catalog)
        val request = ProjectPicker(choices, prompt = ProjectPrompt("Claude", "Claude Code", "task", null))
        var accepted = 0
        request.select(choices.first(), null) { fail() }
        request.select(choices.first(), ProjectPicker(choices)) { fail() }
        request.select(choices.first().copy(), request) { fail() }
        repeat(2) { request.select(choices.first(), request) { accepted++ } }
        assertEquals(1, accepted)
    }

    @Test fun identicalModelNamesCannotCrossCustomEndpoints() {
        val config = CustomAgentConfig(endpoint = "https://a.invalid", model = "same")
        val endpoint = config.draftEndpoint("Orion", 3)
        val draft = ProjectDraft(one, "Orion", "same", "local", endpoint)
        assertTrue(draft.isCurrent(catalog, "Orion", "same", "local", endpoint))
        assertFalse(draft.isCurrent(catalog, "Orion", "same", "local",
            config.copy(endpoint = "https://b.invalid").draftEndpoint("Orion", 3)))
        assertFalse(draft.isCurrent(catalog, "Orion", "same", "local",
            config.copy(model = "different").draftEndpoint("Orion", 3)))
        assertNull(config.draftEndpoint("Codex", 3))
        assertFalse(draft.windowUi().containsValue(config.endpoint))
    }

    @Test fun credentialOnlyChangeInvalidatesProjectAndEitherCustomHandoffDirection() {
        val original = CustomAgentConfig("https://a.invalid", "same", "fixture-secret")
        val reviewed = requireNotNull(original.draftEndpoint("Orion", 1))
        val replacement = original.copy(apiKey = "replacement").draftEndpoint("Orion", 2)
        val draft = ProjectDraft(one, "Orion", "same", "local", reviewed)
        assertFalse(draft.isCurrent(catalog, "Orion", "same", "local", replacement))
        assertFalse(draft.toString().contains(original.apiKey))
        assertFalse(draft.windowUi().containsValue(original.apiKey))
        fun handoff(provider: String) = HandoffRequest(
            ShellWindow("chat", WindowType.Agent, one.id, "Test", ui = mapOf("provider" to provider)), reviewed)
        assertTrue(handoff("Orion").current("Codex", reviewed))
        assertFalse(handoff("Orion").current("Codex", replacement))
        assertFalse(handoff("Codex").current("Orion", replacement))
        assertTrue(handoff("Codex").current("Claude", replacement))
        assertFalse(handoff("Codex").current("Orion", original.draftEndpoint("Orion", 3)))
    }

    @Test fun commandRoutingIsExplicit() {
        assertEquals("", projectQuery("Orion, please list projects!"))
        assertEquals("my app", projectQuery("Switch to project My App"))
        assertEquals("1", projectQuery("open project 1"))
        assertNull(projectQuery("open projects/test"))
        assertNull(projectQuery("create project orbit"))
        assertNull(projectQuery("write a project switcher"))
        assertNull(projectQuery("switch to editor"))
    }

    @Test fun ambiguousNamesRequireSelectionAndExactIdsResolve() {
        val options = state.projectDestinations(catalog)
        assertNull(options.singleOrNull { it.matches("ORBIT") })
        assertEquals(editor, options.single { it.matches("1") }.window)
        assertEquals(files, options.single { it.matches("2") }.window)
    }

    @Test fun reviewedTargetsRejectStaleCatalogAndPaneChanges() {
        val choice = state.projectDestinations(catalog).first()
        assertTrue(choice.currentIn(state, catalog))
        assertFalse(choice.currentIn(state, listOf(two)))
        assertFalse(choice.currentIn(state, listOf(one.copy(root = File("changed")))))
        assertFalse(choice.currentIn(state.copy(windows = listOf(editor, preview.copy(open = false))), catalog))
        assertFalse(choice.currentIn(state.copy(windows = listOf(editor, preview.copy(title = "Changed"))), catalog))
        assertFalse(choice.currentIn(state.copy(windows = listOf(preview, editor)), catalog))
        assertFalse(choice.currentIn(state.focusWindow(editor.id, false), catalog))
    }

    @Test fun neverStartsToolsOrSurfacesMixedSplit() {
        val fallback = files.copy(id = "fallback", projectId = one.id)
        for (partner in listOf(preview.copy(projectId = two.id), preview.copy(ui = preview.ui - "testedDemoSha256"),
            preview.copy(type = WindowType.Terminal), preview.copy(type = WindowType.Agent), preview.copy(type = WindowType.Git))) {
            val blocked = state.copy(windows = listOf(editor, partner))
            assertNull(blocked.projectDestinations(catalog).first().window)
            val safe = blocked.copy(windows = blocked.windows + fallback)
            assertEquals(fallback, safe.projectDestinations(catalog).first().window)
        }
    }

    @Test fun minimizedPairRestoresTogetherAndJumpBackKeepsJobsAndWindows() {
        val choice = state.projectDestinations(catalog).first()
        val switched = state.focusWindow(choice.window!!.id, true)
        assertEquals(listOf("e", "p"), switched.windows.take(2).map { it.id })
        assertTrue(switched.windows.none { it.ui["min"] == "1" })
        val back = switched.restoreReturnPoint()
        assertEquals(files.id, back.activeId)
        assertEquals(state.jobs, back.jobs)
        assertEquals(state.windows.size, back.windows.size)
    }
}
