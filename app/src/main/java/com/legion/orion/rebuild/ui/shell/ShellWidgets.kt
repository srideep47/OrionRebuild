package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal typealias LaunchTool = (WindowType, String?, String?, Boolean) -> Unit

internal fun List<Project>.nameOf(id: String?) = firstOrNull { it.id == id }?.name ?: "No project"
internal fun List<Project>.tileColor(id: String?): Color {
    val index = indexOfFirst { it.id == id }
    return if (index < 0) OrionColors.surface4 else OrionColors.projectColors[index % OrionColors.projectColors.size]
}

@Composable
internal fun ProjectMark(projects: List<Project>, id: String?, size: TileSize = TileSize.Shelf) {
    ProjectTile(projects.firstOrNull { it.id == id }?.name?.take(1)?.uppercase() ?: "–", projects.tileColor(id), size = size)
}

internal fun WindowType.icon(): ImageVector = when (this) {
    WindowType.Agent -> OrionIcons.AgentTools
    WindowType.Files, WindowType.Projects -> OrionIcons.Files
    WindowType.Editor -> OrionIcons.Editor
    WindowType.Git -> OrionIcons.Git
    WindowType.Build -> OrionIcons.Build
    WindowType.Packages -> OrionIcons.InstallTool
    WindowType.Vm -> OrionIcons.VirtualMachine
    WindowType.Desktop -> OrionIcons.LinuxDesktop
    WindowType.Settings -> OrionIcons.Settings
    WindowType.Browser -> OrionIcons.Browser
    WindowType.Preview -> OrionIcons.Play
    WindowType.Terminal -> OrionIcons.Editor
}

internal val ShellState.openWindows get() = windows.filter { it.open }
internal fun ShellState.jobFor(w: ShellWindow): ShellJob? {
    val linked = jobs.filter { it.windowId == w.id || it.id in w.jobIds }
    return linked.find { it.id == w.ui["jobId"] }
        ?: linked.filter { it.active }.minWithOrNull(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
        ?: linked.maxByOrNull { it.updatedAt }
}

internal val ShellJob.priority: Int get() = when (state) {
    OrionJobState.NeedsYou -> 0
    OrionJobState.Failed -> 1
    OrionJobState.Interrupted -> 2
    OrionJobState.Running -> 3
    OrionJobState.Finished -> 4
}
internal val ShellState.attention get() = jobs.filter { it.state == OrionJobState.NeedsYou || it.state == OrionJobState.Failed ||
    (it.state == OrionJobState.Finished && !it.seen) }.sortedByDescending { it.updatedAt }

@Composable
internal fun ShellText(text: String, modifier: Modifier = Modifier, size: Int = 13,
                       color: Color = OrionColors.secondaryLabel, lines: Int = 1, bold: Boolean = false) {
    Text(text, modifier, style = (if (bold) OrionType.rowTitle else OrionType.body).copy(fontSize = size.sp),
        color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun ShellAction(text: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center) { ShellText(text, color = OrionColors.accent, bold = true) }
}

@Composable
internal fun ShellIcon(icon: ImageVector, label: String, onClick: () -> Unit, fill: Color = OrionColors.surface2,
                       side: Dp = 44.dp, corner: Dp = 16.dp, size: Dp = 21.dp) {
    Box(Modifier.size(side).clip(RoundedCornerShape(corner)).background(fill)
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size), tint = OrionColors.label)
    }
}

@Composable
internal fun SearchBox(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    BasicTextField(value, onChange, modifier = modifier.heightIn(min = 44.dp)
        .background(OrionColors.surface2, RoundedCornerShape(14.dp)).semantics { contentDescription = hint }
        .padding(horizontal = 12.dp),
        singleLine = true, textStyle = OrionType.body.copy(fontSize = 15.sp, color = OrionColors.label),
        cursorBrush = SolidColor(OrionColors.accent),
        decorationBox = { input ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(OrionIcons.Search, null, Modifier.size(17.dp), tint = OrionColors.secondaryLabel)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) ShellText(hint, size = 15)
                    input()
                }
            }
        })
}
