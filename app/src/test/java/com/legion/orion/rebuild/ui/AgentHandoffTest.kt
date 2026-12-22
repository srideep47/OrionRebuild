package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.shell.*
import org.junit.Assert.*
import org.junit.Test

class AgentHandoffTest {
    private val chat = ShellWindow("w", WindowType.Agent, "orbit", "Chat",
        ui = mapOf("provider" to "Codex", "view" to "chat"))
    private fun state(current: ShellWindow) = ShellState(windows = listOf(current))

    @Test fun ignoresLayoutAndTitleChangesDuringExit() {
        val moved = chat.copy(title = "renamed", ui = chat.ui + ("min" to "1"))
        assertEquals(moved, state(moved).agentHandoffTarget(chat, Agent.Codex))
    }

    @Test fun rejectsReplacementDuringHistoryRead() {
        for (replacement in listOf(chat.copy(projectId = "other"), chat.copy(id = "other"),
            chat.copy(type = WindowType.Terminal), chat.copy(open = false),
            chat.copy(ui = chat.ui + ("provider" to "Claude")),
            chat.copy(ui = chat.ui + ("view" to "terminal")),
            chat.copy(ui = chat.ui + ("agentBuild" to "source")))) {
            assertNull(state(replacement).agentHandoffTarget(chat, Agent.Codex))
        }
    }

    @Test fun firstLaunchAllowsAssignmentButNotAnotherProvider() {
        val blank = chat.copy(ui = emptyMap())
        val assigned = blank.copy(ui = mapOf("provider" to "Claude"))
        assertEquals(assigned, state(assigned).agentHandoffTarget(blank, Agent.Claude))
        assertNull(state(assigned).agentHandoffTarget(blank, Agent.Codex))
        assertNull(state(chat).agentHandoffTarget(chat, Agent.Claude))
    }

    @Test fun pickerAllowsIntentionalReopenAndRejectsStaleRows() {
        val archived = chat.copy(open = false, ui = chat.ui + mapOf("askOrion" to "1", "assistantClosedAt" to "12"))
        assertEquals(archived, state(archived).agentPickerTarget(archived, Agent.Codex))
        assertNull(state(chat).agentPickerTarget(archived, Agent.Codex))
        assertNull(state(archived).agentPickerTarget(chat, Agent.Codex))
        assertNull(state(archived.copy(ui = archived.ui + ("assistantClosedAt" to "13")))
            .agentPickerTarget(archived, Agent.Codex))
    }

    @Test fun closedChatCanPersistOnlyWithinOriginalScope() {
        val closed = chat.copy(open = false)
        assertTrue(state(closed).ownsAgentBinding(chat, Agent.Codex))
        assertFalse(state(closed.copy(projectId = null)).ownsAgentBinding(chat, Agent.Codex))
        assertFalse(state(closed).ownsAgentBinding(chat, Agent.Grok))
    }
}
