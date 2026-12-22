package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.mutableStateOf
import com.legion.orion.rebuild.shell.*
import org.junit.Assert.*
import org.junit.Test

class ConversationSelectionTest {
    private val window = ShellWindow("chat", WindowType.Agent, "project", "Orbit",
        ui = mapOf(ASSISTANT_ORIGIN to "1", "provider" to "Codex", "view" to "chat"))
    private val state = ShellState(windows = listOf(window), activeId = window.id, navigationVersion = 9)

    @Test fun onlyDifferentVisibleAssistantChatsAreOffered() {
        assertEquals("Codex", state.focusedConversation("other")?.provider)
        assertNull(state.focusedConversation("chat"))
        assertNull(state.copy(activeId = null).focusedConversation(null))
        for (ui in listOf(mapOf("provider" to "Codex"), window.ui + ("provider" to "Gemini"),
            window.ui + ("provider" to "unknown"), window.ui + ("setup" to "true"), window.ui + ("min" to "1"))) {
            assertNull(state.copy(windows = listOf(window.copy(ui = ui))).focusedConversation(null))
        }
    }

    @Test fun focusChangeOrReplacementExpiresTheTapWhileHistoryDoesNotRequireFocus() {
        val choice = requireNotNull(state.focusedConversation(null))
        val returned = state.copy(navigationVersion = 11)
        assertFalse(choice.currentIn(returned))
        assertTrue(ConversationSelection(window).currentIn(returned))
        assertFalse(choice.currentIn(state.copy(activeId = null)))
        for (changed in listOf(window.copy(open = false), window.copy(title = "other"),
            window.copy(projectId = "next"), window.copy(ui = window.ui + ("view" to "terminal")),
            window.copy(ui = window.ui + ("agentBuild" to "source")),
            window.copy(ui = window.ui + ("assistantTask" to "linked")),
            window.copy(ui = window.ui + ("provider" to "Claude")))) {
            assertFalse(choice.currentIn(state.copy(windows = listOf(changed))))
        }
        val closed = window.closedAssistant(100)
        val archive = state.copy(windows = listOf(closed), activeId = null)
        assertTrue(ConversationSelection(closed).currentIn(archive))
        assertFalse(ConversationSelection(window).currentIn(archive))
    }

    @Test fun choosingAnotherWindowPreservesBothDraftOriginsAndRequiresReview() {
        val old = DraftDestination("Claude", "old", "", "")
        val current = DraftDestination("Codex", "chat", "", "")
        val drafts = AssistantDrafts(mutableStateOf(""))
        drafts.edit(drafts.current, "typed", old)
        val speech = LiveDraft("show desktop", origin = old)
        val confirmation = drafts.reviewLive(speech, old, null) { false } as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, drafts.reviewLive(speech, old, confirmation) { true })
        assertTrue(drafts.needsReview(current))
        assertEquals("show desktop", drafts.current.value)
        drafts.switch()
        assertEquals("typed", drafts.current.value)
        assertTrue(drafts.needsReview(current))
        assertFalse(drafts.needsReview(old))
    }
}
