package com.legion.orion.rebuild.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.theme.*

internal val SessionBarHeight = 56.dp
internal val SessionRailWidth = 68.dp

/** The five views of one project. Everything else a project can open lives behind one of them. */
internal enum class SessionTab(val label: String, val icon: ImageVector, val type: WindowType) {
    Chat("Chat", OrionIcons.Chat, WindowType.Agent),
    Changes("Changes", OrionIcons.Changes, WindowType.Git),
    Files("Files", OrionIcons.Files, WindowType.Files),
    Terminal("Terminal", OrionIcons.Terminal, WindowType.Terminal),
    Preview("Preview", OrionIcons.Browser, WindowType.Browser);

    fun shows(window: ShellWindow) = when (this) {
        Chat -> window.type == WindowType.Agent
        Changes -> window.type == WindowType.Git
        Files -> window.type == WindowType.Files || window.type == WindowType.Editor || window.type == WindowType.Packages
        Terminal -> window.type == WindowType.Terminal
        Preview -> window.type == WindowType.Browser || window.type == WindowType.Preview || window.type == WindowType.Build ||
            window.type == WindowType.Desktop || window.type == WindowType.Vm
    }

    companion object { fun of(window: ShellWindow) = entries.firstOrNull { it.shows(window) } }
}

internal val ShellWindow.inSession get() = projectId != null && SessionTab.of(this) != null

@Composable
internal fun SessionBar(current: SessionTab?, rail: Boolean, open: (SessionTab) -> Unit, hold: (SessionTab) -> Unit, apps: () -> Unit, modifier: Modifier = Modifier) {
    if (rail) Column(modifier.width(SessionRailWidth).fillMaxHeight().background(OrionColors.bg).selectableGroup(),
        verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
        SessionTab.entries.forEach { TabButton(it, it == current, open, hold, Modifier.fillMaxWidth().weight(1f)) }
        AppsButton(apps, Modifier.fillMaxWidth().weight(1f))
    } else Row(modifier.fillMaxWidth().height(SessionBarHeight).background(OrionColors.bg).selectableGroup(),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        SessionTab.entries.forEach { TabButton(it, it == current, open, hold, Modifier.widthIn(max = 124.dp).fillMaxHeight().weight(1f)) }
        AppsButton(apps, Modifier.widthIn(max = 124.dp).fillMaxHeight().weight(1f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabButton(tab: SessionTab, chosen: Boolean, open: (SessionTab) -> Unit, hold: (SessionTab) -> Unit, modifier: Modifier) {
    val ink by animateColorAsState(if (chosen) OrionColors.label else OrionColors.secondaryLabel, OrionMotion.move(120), label = "Tab")
    val fill by animateColorAsState(if (chosen) OrionColors.surface2 else Color.Transparent, OrionMotion.move(120), label = "Tab fill")
    Column(modifier.combinedClickable(interactionSource = null, indication = null, role = Role.Tab,
        onClickLabel = if (chosen) "View options" else null, onLongClickLabel = "View options", onLongClick = { hold(tab) }) { open(tab) }
        .semantics(mergeDescendants = true) { selected = chosen; contentDescription = tab.label },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.clip(OrionShapes.pill).background(fill).padding(horizontal = 14.dp, vertical = 5.dp)) {
            Icon(tab.icon, null, Modifier.size(19.dp), tint = ink)
        }
        Text(tab.label, style = OrionType.secondary.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
            color = ink, maxLines = 1, softWrap = false)
    }
}

/** Every other Orion app, opened from this session and one step away from it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppsButton(open: () -> Unit, modifier: Modifier) = Column(modifier.combinedClickable(interactionSource = null, indication = null,
    role = Role.Button, onClick = open).semantics(mergeDescendants = true) { contentDescription = "All apps" },
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
    Box(Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) { Icon(OrionIcons.AllApps, null, Modifier.size(19.dp), tint = OrionColors.secondaryLabel) }
    Text("Apps", style = OrionType.secondary.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
        color = OrionColors.secondaryLabel, maxLines = 1, softWrap = false)
}

/** The way back to all sessions. Null where the session list is already on screen. */
/** [layout] opens the choices for this window: full, split, floating, beside another one. */
internal class ShellNav(val waiting: Boolean, val layout: (() -> Unit)? = null, val home: () -> Unit)
internal val LocalShellNav = compositionLocalOf<ShellNav?> { null }

private val ShellWindow.bringsHeader get() = when (type) {
    WindowType.AgentApp -> true
    WindowType.Files, WindowType.Editor, WindowType.Git, WindowType.Build -> projectId != null
    WindowType.Agent -> projectId != null && ui["view"] == "chat" && ui["provider"] != "Orion"
    else -> false
}

/** Screens without a title of their own get the shared one, so every screen starts the same way. */
@Composable
internal fun WithHeader(window: ShellWindow, title: String, project: String?, content: @Composable () -> Unit) {
    val nav = LocalShellNav.current
    if (nav == null || window.bringsHeader) content()
    else BoxWithConstraints(Modifier.fillMaxSize().background(OrionColors.bg)) {
        val room = maxHeight >= 240.dp
        Column(Modifier.fillMaxSize()) {
            if (room) com.legion.orion.rebuild.ui.ToolHeader(title, project)
            CompositionLocalProvider(LocalShellNav provides null) { Box(Modifier.weight(1f).fillMaxWidth()) { content() } }
        }
    }
}

/** The session a tool was opened from. It keeps the session's views on screen while the tool is in front. */
internal const val FROM_SESSION = "fromSession"

/**
 * One window of an agent's app: the sessions beside it when there is room, the five views, and the content.
 * [glide] content reaches down behind the views and the keyboard and moves only its composer.
 */
@Composable
internal fun SessionFrame(tab: SessionTab?, typing: Boolean, glide: Boolean, open: (SessionTab) -> Unit, hold: (SessionTab) -> Unit, apps: () -> Unit,
                          sidebar: (@Composable () -> Unit)?, content: @Composable () -> Unit) {
    val body = remember { movableContentOf<@Composable () -> Unit> { it() } }
    BoxWithConstraints(Modifier.fillMaxSize().background(OrionColors.bg)) {
        val low = maxHeight < 480.dp && maxWidth >= 600.dp
        val beside = sidebar != null && maxWidth >= 900.dp && maxHeight >= 420.dp
        val bar = tab != null && !low && !typing && maxHeight >= 240.dp
        // Plain padding: the gesture bar is already taken off here, and an inset padding would take it off again.
        // The space stays reserved while typing, so a chat does not jump when the keyboard starts to move.
        val edge = WindowInsets.ime.exclude(WindowInsets.systemBars).union(WindowInsets(bottom = if (tab != null && !low) SessionBarHeight else 0.dp))
        Row(Modifier.fillMaxSize()) {
            if (beside) sidebar!!()
            if (tab != null && low && !typing) SessionBar(tab, true, open, hold, apps)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Box(if (glide) Modifier.fillMaxSize().padding(edge.asPaddingValues())
                    else Modifier.fillMaxSize().padding(bottom = if (bar) SessionBarHeight else 0.dp)) { body(content) }
                androidx.compose.animation.AnimatedVisibility(bar, Modifier.align(Alignment.BottomCenter),
                    enter = androidx.compose.animation.fadeIn(OrionMotion.enter(160)), exit = androidx.compose.animation.fadeOut(OrionMotion.exit(90))) {
                    if (tab != null) SessionBar(tab, false, open, hold, apps)
                }
            }
        }
    }
}
