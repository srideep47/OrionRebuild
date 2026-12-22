package com.legion.orion.rebuild.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.workspace.ProjectDoctor
import kotlinx.coroutines.CancellationException

@Composable
internal fun ProjectDoctorSheet(project: Project?, directory: String, model: WorkspaceViewModel, close: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var report by remember(project?.id, directory, revision) { mutableStateOf<ProjectDoctor.Report?>(null) }
    var error by remember(project?.id, directory, revision) { mutableStateOf<String?>(null) }
    LaunchedEffect(project?.id, directory, revision) {
        try {
            report = model.inspectProject(requireNotNull(project) { "Choose a project first." }, directory)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e.message ?: "Could not inspect the project."
        }
    }
    OrionSheet("Developer tools", close, subtitle = directory.ifBlank { project?.name ?: "Workspace" }) {
        Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .68f).dp)
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val result = report
            when {
                error != null -> Text(error.orEmpty(), style = OrionType.body)
                result == null -> {
                    OrionLinearProgress(modifier = Modifier.fillMaxWidth())
                    Text("Checking project files and available commands…", style = OrionType.secondary)
                }
                else -> {
                    ListCard(color = OrionColors.surface2) {
                        OrionRow("Android build kit", value = if (result.androidReady) "Ready" else "Check setup", divider = true)
                        OrionRow("Hardware profile", value = result.profile, divider = true)
                        OrionRow("Suggested build workers", value = result.workers.toString(), divider = true)
                        OrionRow("Gradle heap", value = if (result.gradleHeapMib >= 512)
                            result.gradleHeapMib.toString() + " MiB" else "Low memory")
                    }
                    Text("New builds and terminals adapt to available RAM, heat and other work. Running tasks keep their launch settings.", style = OrionType.secondary)
                    SectionHeader("Project checks")
                    if (result.inventory.limited) Text("Scan limit reached. Open a smaller folder to check the rest.", style = OrionType.secondary)
                    if (result.inventory.modules.isEmpty()) Text("No recognized build files here. Open a repository folder to check its toolchain.", style = OrionType.secondary)
                    for (item in result.inventory.modules) {
                        val missing = result.missing(item)
                        ListCard(color = OrionColors.surface2) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(item.stack + if (item.folder == ".") "" else " · " + item.folder, style = OrionType.rowTitle)
                                if (missing.isNotEmpty()) Text("Missing on PATH · " + missing.joinToString(), style = OrionType.body.copy(color = OrionColors.needsYouText))
                                else if (item.requires.isNotEmpty()) Text("Found · " + item.requires.joinToString(), style = OrionType.secondary)
                                Text(item.hint, style = OrionType.secondary)
                            }
                        }
                    }
                    SectionHeader("Available in Ubuntu")
                    Text(result.available.sorted().joinToString("  ·  ").ifBlank { "No recognized tools" }, style = OrionType.code)
                    Text("Checks file names and command availability. Dependencies, versions and logins are not verified. No project code was run.", style = OrionType.secondary)
                }
            }
            if (error != null || report != null) PillButton("Check again", { revision++ }, style = PillStyle.Tinted)
        }
    }
}
