package com.legion.orion.rebuild.ui.shell

import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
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
    // The colour belongs to the project, not to its position, so it never changes as the list reorders.
    return if (id == null || id == com.legion.orion.rebuild.workspace.DRIVE_ID || none { it.id == id }) OrionColors.surface4
    else OrionColors.projectColors[Math.floorMod(id.hashCode(), OrionColors.projectColors.size)]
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
    WindowType.AgentApp -> OrionIcons.Chat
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
        WindowType.Editor -> ui["document"]?.substringAfterLast('/')?.ifBlank { "Editor" }
        WindowType.Browser, WindowType.Preview -> ui["url"]?.substringAfter("://")?.substringBefore('/')?.takeIf { it.isNotEmpty() }
        // A session goes by what was asked, so three Codex windows read differently.
        WindowType.Agent -> sessionTitle.takeIf { isSession && ui["provider"] != "Orion" && !isAssistantWindow && it != "New session" }
        else -> null
    } ?: return title
    return if (type == WindowType.Editor || type == WindowType.Agent) detail else "${type.label} · $detail"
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
    state == OrionJobState.NeedsYou || (!seen && (state == OrionJobState.Failed || state == OrionJobState.Interrupted))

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
    JobKind.Agent -> details["setup"] != "true" && com.legion.orion.rebuild.ui.Agent.entries.any { it.name == details["provider"] }
    JobKind.Terminal, JobKind.Server -> true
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
    Agent.Grok -> Color(0xFFAEAEB2)
}

@Composable
internal fun AssistantOrb(size: Int) {
    Canvas(Modifier.size(size.dp)) {
        val d = this.size.minDimension
        drawCircle(Brush.radialGradient(listOf(Color(0xFFD9FAFF), Color(0xFF61C4FC), Color(0xFF6C74F6),
            Color(0xFF382E84)), center = Offset(d * .35f, d * .24f), radius = d * .72f), d * .37f)
        rotate(-32f) {
            drawArc(Color(0xFFE1F4FF), -25f, 225f, false, Offset(0f, d * .355f),
                Size(d, d * .29f), style = Stroke(d * .049f))
            drawCircle(Color.White, d * .055f, Offset(.92f * d, .34f * d))
        }
    }
}

/** Fills the area and goes on behind the status bar, the navigation bar and the camera cutout around it. */
@Composable
internal fun Modifier.behindBars(color: Color): Modifier {
    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return drawBehind {
        val left = edges.getLeft(this, layoutDirection).toFloat()
        val top = edges.getTop(this).toFloat()
        drawRect(color, Offset(-left, -top), androidx.compose.ui.geometry.Size(
            size.width + left + edges.getRight(this, layoutDirection), size.height + top + edges.getBottom(this)))
    }
}

// A single cached sky. No wallpaper bitmaps, clocks, or continuously running animations.
@Composable
internal fun HomeWallpaper(modifier: Modifier, switcher: Boolean = false, covered: () -> Float = { 0f }) {
    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Spacer(modifier.drawWithCache {
        // The desktop is laid out inside the system bars, but its sky goes on behind them.
        val left = edges.getLeft(this, layoutDirection).toFloat()
        val top = edges.getTop(this).toFloat()
        val corner = Offset(-left, -top)
        val full = androidx.compose.ui.geometry.Size(size.width + left + edges.getRight(this, layoutDirection), size.height + top + edges.getBottom(this))
        val w = size.width
        val h = size.height
        val sky = Brush.linearGradient(listOf(Color(0xFF142345), Color(0xFF090F22), Color(0xFF231B43)),
            Offset.Zero, Offset(w * .8f, h))
        val horizon = Offset(w * .76f, h * .775f)
        val radius = maxOf(w * 1.45f, h)
        val center = horizon + Offset(0f, radius)
        val light = Brush.radialGradient(listOf(Color(0xCC779BFF), Color(0x664F62D7), Color.Transparent),
            horizon, (h * .34f).coerceAtLeast(1f))
        val planet = Brush.radialGradient(
            0f to Color(0xFF080E1D), .93f to Color(0xFF0A1123), .988f to Color(0xFF192955),
            .998f to Color(0xFF4779CB), 1f to Color(0xFFAFE3FF), center = center, radius = radius.coerceAtLeast(1f))
        val random = kotlin.random.Random(47)
        val stars = List(95) { Offset(random.nextFloat() * w, random.nextFloat() * h) }
        onDrawBehind {
            drawRect(sky, corner, full)
            drawRect(light, corner, full)
            stars.forEachIndexed { i, star ->
                drawCircle(Color.White.copy(alpha = if (i % 7 == 0) .48f else .19f),
                    if (i % 7 == 0) .85.dp.toPx() else .5.dp.toPx(), star)
            }
            drawCircle(planet, radius, center)
            // A full-screen window has its own colour up there.
            val hidden = covered()
            if (hidden > 0f) drawRect(OrionColors.bg, corner, full.copy(height = top), alpha = hidden)
            if (switcher) drawRect(Color.Black.copy(alpha = .5f))
        }
    })
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun rememberKeyboardVisible(): Boolean {
    // Where the keyboard is going, not where it is, so screens change once per opening and not once per frame.
    val target = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    val reported by remember(target, density) { derivedStateOf { target.getBottom(density) > 0 } }
    return if (android.os.Build.VERSION.SDK_INT >= 30) reported else reported || rememberKeyboardResize()
}

/** Older Android versions can shrink the window without reporting the keyboard. */
@Composable
private fun rememberKeyboardResize(): Boolean {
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
