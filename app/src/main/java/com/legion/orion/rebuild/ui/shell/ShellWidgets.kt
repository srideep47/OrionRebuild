package com.legion.orion.rebuild.ui.shell

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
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
    WindowType.TaskManager -> OrionIcons.Activity
}

internal val ShellState.openWindows get() = windows.filter { it.open }

/**
 * The name people see for a window. It names the window by what it shows (a folder, a file, a site)
 * so two windows of the same tool read differently. The stored title stays unique for persistence.
 */
internal val ShellWindow.displayTitle: String get() {
    if (ui.containsKey(LINUX_APP_ID)) return title
    val detail = when (type) {
        WindowType.Files -> ui["directory"]?.trim('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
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
        contentAlignment = Alignment.Center) { ShellText(text, color = OrionColors.accentText, bold = true) }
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

internal val LocalProjectFrame = compositionLocalOf { false }
internal class ProjectActions(val pickAgent: () -> Unit, val openBeside: (WindowType) -> Unit)
internal val LocalProjectActions = staticCompositionLocalOf<ProjectActions?> { null }

internal fun agentMonogram(name: String) = when (name) {
    "Claude" -> "CC"
    "Codex" -> "CX"
    "Antigravity" -> "AG"
    "Grok" -> "GB"
    "Orion" -> "O"
    else -> name.take(2).uppercase()
}

internal fun agentColor(agent: Agent): Color = when (agent) {
    Agent.Claude -> Color(0xFFD97757)
    Agent.Codex -> Color.White
    Agent.Antigravity -> Color(0xFF8AB4F8)
    Agent.Gemini -> Color(0xFFC58AF9)
    Agent.Grok -> Color(0xFFAEAEB2)
}

@Composable
internal fun AssistantOrb(size: Int) {
    Canvas(Modifier.size(size.dp)) {
        drawCircle(Brush.radialGradient(listOf(Color(0xFF64D2FF), Color(0xFF0A84FF), Color(0xFF5E5CE6), Color(0xFFBF5AF2)),
            center = Offset(this.size.width * .3f, this.size.height * .3f), radius = this.size.width))
    }
}

@Composable
internal fun HomeWallpaper(modifier: Modifier, switcher: Boolean = false) {
    Canvas(modifier) {
        drawRect(Color(0xFF04050B))
        fun glow(x: Float, y: Float, rx: Float, ry: Float, color: Color, stop: Float) {
            val origin = Offset(size.width * x, size.height * y)
            val radius = size.width * rx * stop
            scale(1f, size.height * ry * stop / radius, origin) {
                drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), origin, radius), radius, origin)
            }
        }
        if (!switcher) glow(.08f, .96f, .80f, .45f, Color(0xFF0B3A4C), .60f)
        glow(.95f, .62f, .90f, .55f, Color(0xFF3A1A5C), .62f)
        glow(.15f, .08f, 1.20f, .60f, Color(0xFF1F2A63), .60f)
        if (switcher) drawRect(Color.Black.copy(alpha = .5f))
    }
}

@Composable
internal fun rememberKeyboardVisible(): Boolean {
    val view = LocalView.current
    var visible by remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val frame = Rect()
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            view.getWindowVisibleDisplayFrame(frame)
            val screen = view.rootView.height
            visible = screen > 0 && screen - frame.bottom > screen * 0.15f
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return visible
}

@Composable
internal fun AgentPickerSheet(projectName: String, current: Agent?, running: Set<Agent>, dismiss: () -> Unit,
                              pick: (Agent) -> Unit, setup: () -> Unit) {
    OrionSheet("Switch or open AI agent", dismiss, subtitle = "in $projectName") {
        ListCard(color = OrionColors.surface2) {
            listOf(Agent.Claude, Agent.Codex, Agent.Antigravity, Agent.Gemini, Agent.Grok).forEach { agent ->
                OrionRow(agent.label.removeSuffix(" CLI"),
                    leading = {
                        Box(Modifier.size(34.dp).background(agentColor(agent), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            Text(agentMonogram(agent.name), style = OrionType.rowTitle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                        }
                    },
                    value = when { agent == current -> "Current"; agent in running -> "Open"; else -> null },
                    onClick = { pick(agent) })
            }
        }
        ShellText("Each agent needs its own sign-in once.", Modifier.padding(horizontal = 4.dp), size = 13, lines = 2)
        PillButton("Set up or sign in to agents", setup)
    }
}
