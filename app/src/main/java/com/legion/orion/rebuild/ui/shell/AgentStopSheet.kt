package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal fun isAgentStopCommand(input: String): Boolean =
    input.trim().lowercase().trimEnd('.', '!').removePrefix("orion, ").removePrefix("please ") in
        setOf("stop agent job", "stop an agent job", "stop one job", "stop job", "cancel agent job")

@Composable
internal fun ColumnScope.AgentStopSheet(
    shell: ShellState, projects: List<Project>, cancel: () -> Unit, stop: (AgentJobStop) -> Unit,
) {
    var review by remember { mutableStateOf<AgentJobStop?>(null) }
    val selected = review
    var closed by remember { mutableStateOf(false) }
    fun dismiss() {
        if (closed) return
        closed = true
        review = null
        cancel()
    }
    val back = { if (selected == null) dismiss() else review = null }
    BackHandler(onBack = back)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (selected == null) "Choose a job" else "Stop this job?",
            Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Cancel", ::dismiss)
    }
    fun description(job: AgentJobStop): String {
        val location = projects.firstOrNull { it.id == job.projectId }?.name ?: job.projectId ?: "No project"
        val status = if (job.state == OrionJobState.NeedsYou) "Needs you" else "Running"
        return listOf(job.provider, location, status, job.id.take(8)).joinToString(" / ")
    }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (selected == null) {
            val choices = shell.agentJobStops()
            item {
                Text(if (choices.isEmpty()) "No active Ask Orion agent jobs."
                    else "Choose one agent job to review. Stop reading controls narration separately.",
                    style = OrionType.secondary)
            }
            items(choices, key = { it.id }) { job ->
                OrionRow(job.windowTitle + " / " + job.jobTitle, subtitle = description(job),
                    divider = true, onClick = { if (!closed && review == null) review = job })
            }
        } else {
            val current = selected.currentIn(shell)
            item {
                Text(selected.windowTitle + " / " + selected.jobTitle, style = OrionType.rowTitle)
                Text(description(selected), style = OrionType.secondary)
                Text(selected.id, style = OrionType.secondary)
            }
            item {
                Text(when {
                    !current -> "The job changed or finished. Choose again."
                    selected.terminal -> "This ends the agent terminal session. Unsaved work may be lost."
                    selected.provider == "Orion" -> "This interrupts the selected task. Changes already made will remain."
                    else -> "Stopping clears queued messages in this chat. Changes already made will remain."
                }, style = OrionType.body)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Back", back)
                    PillButton("Stop job", {
                        if (!closed && review === selected && current) {
                            closed = true
                            review = null
                            stop(selected)
                        }
                    }, enabled = current, style = PillStyle.Destructive)
                }
            }
        }
    }
}
