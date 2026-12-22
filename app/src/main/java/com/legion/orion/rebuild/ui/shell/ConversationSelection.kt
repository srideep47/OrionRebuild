package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.isAssistantWindow
import com.legion.orion.rebuild.ui.Agent

/** A user selection changes only the remembered provider and window, never the chat contents. */
internal class ConversationSelection(val window: ShellWindow, private val focusVersion: Long? = null) {
    val provider get() = window.ui["provider"]

    fun currentIn(shell: ShellState): Boolean {
        val name = provider ?: return false
        if (name != "Orion" && Agent.entries.none { it.name == name }) return false
        val item = shell.assistantTarget(name, window) ?: return false
        if (!item.isAssistantWindow || item.ui["setup"] == "true" || item.title != window.title ||
            item.assistantTaskId != window.assistantTaskId) return false
        return focusVersion == null || (shell.navigationVersion == focusVersion &&
            shell.activeWindow?.id == item.id && item.ui["min"] != "1")
    }
}

internal fun ShellState.focusedConversation(selectedId: String?): ConversationSelection? {
    val focused = activeWindow ?: return null
    if (focused.id == selectedId || !focused.isAssistantWindow || focused.ui["min"] == "1") return null
    return ConversationSelection(focused, navigationVersion).takeIf { it.currentIn(this) }
}
