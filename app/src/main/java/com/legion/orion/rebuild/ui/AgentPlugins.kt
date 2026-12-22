package com.legion.orion.rebuild.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.runtime.AndroidBlender
import com.legion.orion.rebuild.ui.theme.ListCard
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionRow
import com.legion.orion.rebuild.ui.theme.OrionSheet
import com.legion.orion.rebuild.ui.theme.OrionSwitch
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import com.legion.orion.rebuild.workspace.DRIVE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class BlenderAvailability(val canLaunch: Boolean, val canControlScene: Boolean)

@Composable
internal fun AgentPluginsSheet(
    projectId: String?,
    projectName: String,
    model: WorkspaceViewModel,
    dismiss: () -> Unit,
) {
    val enabledProjects by model.blenderPluginProjects.collectAsStateWithLifecycle()
    val workspace by model.state.collectAsStateWithLifecycle()
    val canEnable = projectId != null && projectId != DRIVE_ID && workspace.projects.any { it.id == projectId }
    val enabled = canEnable && projectId in enabledProjects
    val browserOff by model.browserOffProjects.collectAsStateWithLifecycle()
    val hasProject = projectId != null && workspace.projects.any { it.id == projectId }
    val app = LocalContext.current.applicationContext
    var availability by remember(app) { mutableStateOf<BlenderAvailability?>(null) }
    LaunchedEffect(app) {
        availability = withContext(Dispatchers.IO) {
            val state = AndroidBlender.status(app)
            BlenderAvailability(state.optBoolean("launchable"), state.optBoolean("sceneControl"))
        }
    }

    OrionSheet("Plugins", dismiss) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ListCard {
                OrionRow(
                    "Browser",
                    subtitle = "Agents can open, read and use web pages. Orion asks before each new site.",
                    divider = false,
                    leading = { Icon(OrionIcons.Browser, null, Modifier.size(24.dp), tint = OrionColors.accentText) },
                    trailing = {
                        OrionSwitch(
                            checked = hasProject && projectId !in browserOff,
                            onChange = if (hasProject) ({ model.setAgentBrowser(projectId!!, it) }) else null,
                            modifier = Modifier.semantics { contentDescription = "Let agents use the browser in this project" },
                        )
                    },
                )
            }
            ListCard {
                OrionRow(
                    "Blender",
                    subtitle = when {
                        !canEnable -> "Open a project folder to enable"
                        enabled -> "On for $projectName"
                        else -> "Off for $projectName"
                    },
                    divider = true,
                    leading = { Icon(OrionIcons.Cube, null, Modifier.size(24.dp), tint = OrionColors.accentText) },
                    trailing = {
                        OrionSwitch(
                            checked = enabled,
                            onChange = if (canEnable) ({ model.setBlenderPluginEnabled(projectId, it) }) else null,
                            modifier = Modifier.semantics { contentDescription = "Enable Blender for this project" },
                        )
                    },
                )
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Agents in this project can inspect the open Blender scene, run Python, and bring outputs into the project.",
                        style = OrionType.secondary)
                    Text(
                        when (val installed = availability) {
                            null -> "Checking the native Blender companion…"
                            else -> when {
                                installed.canControlScene -> "Native companion ready"
                                installed.canLaunch -> "Blender opens for manual editing. Agent control requires the Orion Blender companion."
                                else -> "Install the Orion Blender companion for agent control."
                            }
                        },
                        style = OrionType.secondary,
                    )
                    if (enabled && availability?.canControlScene == true) {
                        Text("Keep Blender visible while the agent works.", style = OrionType.secondary)
                        SelectionContainer {
                            Text("orionctl blender inspect --wait", style = OrionType.code)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (availability?.canLaunch == true) {
                PillButton("Open Blender", {
                    runCatching(model::openAndroidBlender)
                        .onSuccess { launched -> if (launched != null) dismiss() else model.notice("Blender is not installed.") }
                        .onFailure { model.notice(it.message ?: "Android could not open Blender.") }
                })
            }
            PillButton("Done", dismiss, style = PillStyle.Primary)
        }
    }
}
