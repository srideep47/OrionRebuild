package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import org.junit.Assert.*
import org.junit.Test

class ProjectAgentPickerTest {
    private val source = ShellWindow("source", WindowType.Agent, "workspace", "Claude Code",
        ui = mapOf("provider" to "Claude"))
    private val target = source.copy(id = "a", title = "Codex 2", ui = mapOf("provider" to "Codex"))
    private val minimized = target.copy(id = "b", title = "Codex 3", ui = target.ui + ("min" to "1"))
    private val origin = requireNotNull(source.pickerOrigin())
    private val shell = ShellState(windows = listOf(source, target, minimized), activeId = target.id)

    @Test fun onlyOpenSessionsInTheSameProjectAreListed() {
        val state = shell.copy(windows = shell.windows + listOf(
            target.copy(id = "other", projectId = "different"),
            target.copy(id = "setup", ui = target.ui + ("setup" to "true")),
            target.copy(id = "closed", open = false),
            target.copy(id = "terminal", type = WindowType.Terminal),
        ))
        assertEquals(source, origin.resolve(state))
        assertEquals(listOf(target, minimized), origin.sessions(state, Agent.Codex))
        assertEquals(minimized, origin.target(state, minimized))
        assertNull(source.copy(projectId = null).pickerOrigin())
        assertNull(source.copy(ui = mapOf("provider" to "Orion")).pickerOrigin())
    }

    @Test fun changedScopeOrReplacedTargetRejectsDelayedTap() {
        for (replacement in listOf(target.copy(id = "replacement"), target.copy(projectId = "elsewhere"),
            target.copy(open = false), target.copy(ui = target.ui + ("view" to "terminal")),
            target.copy(ui = target.ui + ("agentBuild" to "source")))) {
            assertNull(origin.target(shell.copy(windows = listOf(source, replacement)), target))
        }
        assertNull(origin.target(shell.copy(windows = listOf(source.copy(projectId = "new"), target)), target))
        assertNull(origin.target(shell.copy(windows = listOf(target)), target))
    }

    @Test fun titleNavigationRespectsDuplicateProjectsAndCodingPrompts() {
        val duplicate = target.copy(id = "other", projectId = "different")
        assertEquals(listOf(target), shell.navigationRequest("focus Codex 2")!!.matches)
        assertEquals(listOf(minimized), shell.navigationRequest("restore Codex 3")!!.matches)
        assertEquals(listOf(target, duplicate), shell.copy(windows = shell.windows + duplicate)
            .navigationRequest("minimize Codex 2")!!.matches)
        assertNull(shell.navigationRequest("restore the deleted files from Codex 2"))
    }
}
