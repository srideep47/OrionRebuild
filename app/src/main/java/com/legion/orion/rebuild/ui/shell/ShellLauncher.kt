package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalConfiguration
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

private data class AppTile(val type: WindowType, val label: String = type.label, val provider: String? = null)
private val agents = listOf(AppTile(WindowType.Agent, "Claude Code", "Claude"), AppTile(WindowType.Agent, "Codex", "Codex"),
    AppTile(WindowType.Agent, "Antigravity", "Antigravity"), AppTile(WindowType.Agent, "Grok Build", "Grok"), AppTile(WindowType.Agent, "Orion Agent", "Orion"))
private val tools = listOf(AppTile(WindowType.Terminal), AppTile(WindowType.Editor), AppTile(WindowType.Files), AppTile(WindowType.Git),
    AppTile(WindowType.Browser), AppTile(WindowType.Preview), AppTile(WindowType.Build, "Build & Run"), AppTile(WindowType.Desktop, "Linux desktop"),
    AppTile(WindowType.Vm, "VM console"), AppTile(WindowType.Packages, "Install tool"), AppTile(WindowType.Agent, "Agent tools"),
    AppTile(WindowType.Projects), AppTile(WindowType.Settings))
internal fun agentMonogram(name: String) = when (name) {
    "Claude" -> "CC"
    "Codex" -> "CX"
    "Antigravity" -> "AG"
    "Grok" -> "GB"
    "Orion" -> "O"
    else -> name.take(2).uppercase()
}

@Composable
internal fun ShellLauncher(shell: ShellState, projects: List<Project>, startProject: String?, onDismiss: () -> Unit,
                          launch: LaunchTool, newProject: () -> Unit, open: (ShellWindow) -> Unit) {
    var pid by rememberSaveable(startProject) { mutableStateOf(startProject ?: projects.firstOrNull()?.id) }
    var query by rememberSaveable { mutableStateOf("") }
    var background by rememberSaveable { mutableStateOf(false) }
    val recent = shell.openWindows.filter { it.projectId == pid && (it.ui["path"] != null || it.ui["url"] != null) }
    val height = (LocalConfiguration.current.screenHeightDp * .86f).dp
    OrionSheet("Open a window", onDismiss, modifier = Modifier.heightIn(max = 850.dp).height(height), showTitle = false) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                projects.forEach { project ->
                    val selected = project.id == pid
                    Row(Modifier.height(36.dp).clip(OrionShapes.pill).background(if (selected) OrionColors.label else OrionColors.surface2)
                        .clickable(role = Role.Button) { pid = project.id }.padding(start = 7.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        ProjectMark(projects, project.id, TileSize.Overview)
                        ShellText(project.name, color = if (selected) Color.Black else OrionColors.label, bold = true, size = 14)
                    }
                }
                Row(Modifier.height(36.dp).clip(OrionShapes.pill).background(OrionColors.surface2)
                    .clickable(role = Role.Button, onClick = newProject).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(OrionIcons.Add, null, Modifier.size(16.dp), tint = OrionColors.label)
                    ShellText("New", color = OrionColors.label, bold = true, size = 14)
                }
            }
            val pick: (AppTile) -> Unit = { tile -> launch(tile.type, pid, tile.provider, background) }
            val matches: (AppTile) -> Boolean = { it.label.contains(query.trim(), ignoreCase = true) }
            val filteredAgents = agents.filter(matches)
            val filteredTools = tools.filter(matches)
            if (filteredAgents.isNotEmpty()) {
                SectionHeader("Agents")
                AppGrid(filteredAgents, pick)
            }
            if (filteredTools.isNotEmpty()) {
                SectionHeader("Tools")
                AppGrid(filteredTools, pick)
            }
            if (filteredAgents.isEmpty() && filteredTools.isEmpty()) ShellText("No matching tools", Modifier.padding(horizontal = 6.dp))
            SectionHeader("Open it")
            SegmentedControl(listOf("Full screen", "In background"), if (background) 1 else 0, { background = it == 1 }, segmentHeight = 32.dp)
            if (recent.isNotEmpty()) {
                SectionHeader("Recent in ${projects.nameOf(pid)}")
                ListCard(color = OrionColors.surface2) {
                    recent.take(3).forEach { w -> OrionRow(w.ui["path"] ?: w.ui["url"] ?: w.title, onClick = { open(w) }) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        SearchBox(query, { query = it }, "Search tools and commands", Modifier.fillMaxWidth())
    }
}

@Composable
private fun AppGrid(items: List<AppTile>, pick: (AppTile) -> Unit) {
    val columns = if (LocalConfiguration.current.screenWidthDp < 350) 4 else 5
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.chunked(columns).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEach { tile ->
                    Column(Modifier.weight(1f).clickable(role = Role.Button) { pick(tile) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(58.dp).background(if (tile.provider == "Orion") OrionColors.accent else OrionColors.surface2,
                            RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                            when {
                                tile.provider != null -> ShellText(agentMonogram(tile.provider), color = OrionColors.label, size = 17, bold = true)
                                tile.type == WindowType.Terminal -> Text(">_", style = OrionType.code.copy(fontSize = 15.sp))
                                else -> Icon(tile.type.icon(), null, Modifier.size(26.dp), tint = OrionColors.label)
                            }
                        }
                        Text(tile.label, style = OrionType.body.copy(fontSize = 12.sp), textAlign = TextAlign.Center)
                    }
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
