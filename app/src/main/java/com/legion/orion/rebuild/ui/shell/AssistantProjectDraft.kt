package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project

internal fun Project.supportsProvider(provider: String) = provider != "Orion" || id != DRIVE_ID

internal fun projectChatUi(provider: String, project: Project): Map<String, String> {
    require(project.supportsProvider(provider))
    return if (provider == "Orion") mapOf("customProject" to project.id) else mapOf("view" to "chat")
}

internal fun remainingQuery(current: String, submitted: String, shortcut: Boolean): String =
    if (!shortcut && current == submitted) "" else current

/** Model identity only. API credentials are never part of review state. */
internal data class DraftEndpoint(val endpoint: String, val model: String, val revision: Long)

internal fun CustomAgentConfig.draftEndpoint(provider: String, revision: Long): DraftEndpoint? =
    if (provider == "Orion") DraftEndpoint(endpoint, model, revision) else null

internal fun DesktopPrefs.draftEndpoint(provider: String) =
    customAgent.draftEndpoint(provider, connectionRevision)

/** A local draft is staged only after checking the exact workspace and current provider. */
internal data class ProjectDraft(
    val project: Project,
    val provider: String,
    val label: String,
    val text: String,
    val endpoint: DraftEndpoint? = null,
) {
    fun isCurrent(catalog: List<Project>, selected: String, providerLabel: String, query: String,
                  currentEndpoint: DraftEndpoint? = null): Boolean =
        endpoint == currentEndpoint && project.supportsProvider(provider) && selected == provider && providerLabel == label && text.isNotBlank() && query == text &&
            (provider == "Orion" || Agent.entries.any { it.name == provider }) &&
            catalog.singleOrNull { it.id == project.id } == project

    fun windowUi(): Map<String, String> = mapOf("provider" to provider, ASSISTANT_ORIGIN to "1") +
        projectChatUi(provider, project)
}

@Composable
internal fun ReviewProjectDraft(
    draft: ProjectDraft, current: Boolean, temporary: Boolean, cancel: () -> Unit, stage: () -> Unit,
) {
    BackHandler(onBack = cancel)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("New project draft", style = OrionType.sheetTitle)
        Text(draft.label + " in " + draft.project.name, style = OrionType.rowTitle)
        Text(draft.project.id, style = OrionType.secondary)
        Text(draft.text, style = OrionType.body)
        Text(when {
            !current -> "The project, provider or draft changed. Cancel and choose again."
            temporary -> "Create draft saves this temporary voice text on this device in a new chat. Nothing is sent."
            else -> "Opens a new chat with this draft. Review and send it there."
        }, style = OrionType.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Cancel", cancel)
            PillButton("Create draft", stage, enabled = current, style = PillStyle.Primary)
        }
    }
}
