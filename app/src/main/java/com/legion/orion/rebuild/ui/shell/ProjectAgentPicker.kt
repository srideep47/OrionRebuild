package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*

/** A switch belongs to the window that opened the picker, even when another pane has focus. */
internal data class AgentPickerOrigin(val id: String, val project: String, val provider: String) {
    fun resolve(shell: ShellState) = shell.windows.singleOrNull { it.id == id && it.pickerOrigin() == this }

    fun sessions(shell: ShellState, agent: Agent) = shell.windows.filter {
        it.projectId == project && it.ui["provider"] == agent.name && it.pickerOrigin() != null
    }

    fun target(shell: ShellState, reviewed: ShellWindow): ShellWindow? {
        if (resolve(shell) == null || reviewed.projectId != project) return null
        return shell.windows.singleOrNull {
            it.pickerOrigin() != null && it.sameTarget(reviewed) &&
                it.ui["view"] == reviewed.ui["view"] && it.ui["agentBuild"] == reviewed.ui["agentBuild"]
        }
    }

    companion object {
        val saver = listSaver<AgentPickerOrigin?, String>(
            save = { if (it == null) emptyList() else listOf(it.id, it.project, it.provider) },
            restore = { if (it.size == 3) AgentPickerOrigin(it[0], it[1], it[2]) else null },
        )
    }
}

internal fun ShellWindow.pickerOrigin(): AgentPickerOrigin? {
    if (!open || type != WindowType.Agent || projectId == null || ui["setup"] == "true") return null
    val provider = ui["provider"] ?: return null
    if (Agent.entries.none { it.name == provider }) return null
    return AgentPickerOrigin(id, projectId, provider)
}

@Composable
internal fun AgentPickerSheet(
    origin: AgentPickerOrigin, shell: ShellState, projectName: String, model: WorkspaceViewModel,
    dismiss: () -> Unit, focus: (ShellWindow) -> Unit, create: (Agent) -> Unit, beginSetup: () -> Boolean,
) {
    val source = origin.resolve(shell)
    if (source == null) {
        LaunchedEffect(origin) { dismiss() }
        return
    }
    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.refreshProviderReadiness() }
    var selected by rememberSaveable(origin) { mutableStateOf<Agent?>(null) }
    var setup by rememberSaveable(origin) { mutableStateOf(false) }
    val agent = selected
    if (setup && agent != null) {
        CompositionLocalProvider(LocalActionWindow provides source) {
            AgentSetupSheet(agent, model, readiness.getValue(agent), beginAction = beginSetup,
                newChat = { create(agent) }, dismiss = { setup = false })
        }
        return
    }
    OrionSheet(agent?.label ?: "Switch or open AI agent", dismiss, subtitle = "$projectName · ${origin.project.take(8)}") {
        if (agent != null) BackHandler { selected = null }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (agent == null) {
                ListCard(color = OrionColors.surface2) {
                    Agent.entries.forEachIndexed { index, item ->
                        val count = origin.sessions(shell, item).size
                        OrionRow(item.label, leading = { ChatAgentBadge(item, 34.dp) },
                            subtitle = readiness.getValue(item).label,
                            value = when {
                                item.name == origin.provider -> if (count > 1) "Current · $count open" else "Current"
                                count > 0 -> "$count open"
                                else -> null
                            }, divider = index < Agent.entries.lastIndex, disclosure = true,
                            onClick = { selected = item })
                    }
                }
                Text("Choose an agent to switch windows, start a chat or manage setup.", style = OrionType.secondary)
            } else {
                PillButton("All agents", { selected = null })
                val sessions = origin.sessions(shell, agent)
                if (sessions.isNotEmpty()) {
                    SectionHeader("Open in this project")
                    ListCard(color = OrionColors.surface2) {
                        sessions.forEachIndexed { index, window ->
                            val mode = if (window.ui["view"] == "terminal") "Terminal" else "Chat"
                            OrionRow(window.title, subtitle = "$mode · ${window.id.take(8)}",
                                value = if (window.id == origin.id) "Current" else window.conversationLocation,
                                divider = index < sessions.lastIndex, onClick = { focus(window) })
                        }
                    }
                }
                ListCard(color = OrionColors.surface2) {
                    OrionRow("New chat", subtitle = "Keep existing windows open", divider = true,
                        onClick = { create(agent) })
                    OrionRow("Agent setup", subtitle = readiness.getValue(agent).label,
                        disclosure = true, onClick = { setup = true })
                }
            }
        }
    }
}
