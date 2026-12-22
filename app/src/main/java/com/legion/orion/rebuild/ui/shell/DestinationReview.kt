package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal fun DraftDestination.label(shell: ShellState, projects: List<Project>, existing: Boolean): String {
    val agent = Agent.entries.firstOrNull { it.name == provider }?.label ?: provider
    val providerName = if (agentBuild == "source") "$agent (source build)" else agent
    val name = if (model.isBlank()) providerName else "$providerName ($model)"
    if (!existing || window == null) return "$name / New chat"
    val chat = shell.windows.firstOrNull { it.id == window }?.title ?: "Chat"
    val workspace = project?.let { id -> projects.firstOrNull { it.id == id }?.name ?: id.take(8) }
    return listOfNotNull(name, workspace, chat.takeUnless { it == name }, window.take(8), "Archived".takeIf { route?.open == false }).joinToString(" / ")
}

@Composable
internal fun ReviewDestination(
    request: DestinationReview, current: Boolean, shell: ShellState, projects: List<Project>,
    cancel: () -> Unit, stage: () -> Unit,
) {
    val lookup = if (request.command) taskLookup(request.prompt) else null
    val jobs = lookup?.route?.jobs
    val search = lookup != null
    BackHandler(onBack = cancel)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (request.command) "Review command" else "Review destination", style = OrionType.sheetTitle)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Started with " + (request.origin?.label(shell, projects, true) ?: "restored or mixed input"),
                style = OrionType.secondary)
            Text((if (request.command) "Selected " else "Open in ") + request.destination.label(shell, projects, request.command || request.existing), style = OrionType.rowTitle)
            if (request.origin?.window != null && request.origin.window == request.destination.window &&
                (request.origin.route != request.destination.route ||
                    request.origin.bindingRevision != request.destination.bindingRevision)) {
                Text("This conversation was closed, reopened or switched sessions. Check the selected chat.",
                    style = OrionType.secondary)
            }
            if (request.origin?.provider == "Orion" && request.destination.provider == "Orion") {
                when {
                    request.origin.endpoint != request.destination.endpoint ->
                        Text("The custom API endpoint changed.", style = OrionType.secondary)
                    request.origin.connectionRevision != request.destination.connectionRevision ->
                        Text("The saved connection changed. Check the current account before continuing.",
                            style = OrionType.secondary)
                }
            }
            Text(request.prompt, style = OrionType.body)
        }
        Text(if (current && jobs != null) "Show " + jobs.title.lowercase() + " across all workspaces. Nothing is sent, restarted or dismissed."
            else if (current && search) "Search local task history only. Nothing is sent or started."
            else if (current && request.command) "Run a local command or open a new chat draft with this provider. Nothing is sent automatically."
            else if (current) "You can edit this draft in the chat before sending."
            else "The draft or destination changed. Cancel and review again.", style = OrionType.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Cancel", cancel)
            PillButton(if (jobs != null) "Show jobs" else if (search) "Search tasks" else if (request.command) "Run now" else "Open draft", stage, enabled = current, style = PillStyle.Primary)
        }
    }
}
