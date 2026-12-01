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
    WindowType.Terminal -> OrionIcons.Terminal
}

internal val ShellState.openWindows get() = windows.filter { it.open }

/**
 * The name people see for a window. It names the window by what it shows (a folder, a file, a site)
 * so two windows of the same tool read differently. The stored title stays unique for persistence.
 */
internal val ShellWindow.displayTitle: String get() {
    val detail = when (type) {
        // A Files window with a file open is the editor for that file.
        WindowType.Files -> ui["document"]?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }?.let { return it }
            ?: ui["directory"]?.trim('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
        WindowType.Editor -> ui["document"]?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
        WindowType.Browser, WindowType.Preview -> ui["url"]?.substringAfter("://")?.substringBefore('/')?.takeIf { it.isNotEmpty() }
        else -> null
    } ?: return title
    return if (type == WindowType.Editor) detail else "${type.label} · $detail"
}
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
/** A job the user still has to act on: it is waiting for input, or it failed and has not been looked at yet. */
internal val ShellJob.unresolved: Boolean get() =
    state == OrionJobState.NeedsYou || (state == OrionJobState.Failed && !seen)

/** The single attention list shared by the shelf capsule, Home, Activity and Overview. */
internal val ShellState.attention get() = jobs.filter { it.unresolved }
    .sortedWith(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
internal val ShellState.needsYouCount get() = jobs.count { it.state == OrionJobState.NeedsYou }
internal val ShellState.failedCount get() = jobs.count { it.state == OrionJobState.Failed && !it.seen }
internal val ShellState.unseenFinished get() = jobs.filter { it.state == OrionJobState.Finished && !it.seen }
    .sortedByDescending { it.updatedAt }

/** "4 min", "2 h", "3 d" since the job last changed. */
internal fun ShellJob.age(now: Long = System.currentTimeMillis()): String {
    val minutes = ((now - updatedAt) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "$minutes min"
        minutes < 48 * 60 -> "${minutes / 60} h"
        else -> "${minutes / (24 * 60)} d"
    }
}

/** Only jobs Orion can start again with the same command offer Restart or Re-run. */
internal val ShellJob.restartable: Boolean get() = when (kind) {
    JobKind.Build -> details.containsKey("action")
    JobKind.Terminal, JobKind.Agent, JobKind.Server -> true
    else -> false
}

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
