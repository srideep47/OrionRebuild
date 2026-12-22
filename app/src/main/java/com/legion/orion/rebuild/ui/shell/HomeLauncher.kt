package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.WindowType
import androidx.compose.foundation.layout.*
import com.legion.orion.rebuild.shell.ShellWindow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*

internal data class LauncherSection(val title: String, val apps: List<OsApp>)
internal data class LauncherLayout(
    val sections: List<LauncherSection>,
    val dock: List<OsApp> = emptyList(),
    val customAgent: OsApp? = null,
)

// Only move tools to the fixed dock when there is space for both it and the grid.
// Keep new tools, Linux launchers and the Workbench folder discoverable automatically.
internal fun launcherLayout(apps: List<OsApp>, grouped: Boolean): LauncherLayout {
    if (!grouped) return LauncherLayout(listOf(LauncherSection("", apps)))
    val remaining = apps.associateByTo(linkedMapOf()) { it.id }
    fun take(vararg ids: String) = ids.mapNotNull { remaining.remove(it) }
    val dock = take("files", "terminal", "editor", "browser")
    val custom = remaining.remove("Orion")
    val sections = listOf(
        LauncherSection("AI agents", take("Claude", "Codex", "Grok", "Antigravity")),
        LauncherSection("Development", take("git", "build", "linux", ANDROID_BLENDER_APP)),
        LauncherSection("System", take("store", "activity", "taskmanager", "settings")),
        LauncherSection("Installed apps", remaining.values.toList()),
    ).filter { it.apps.isNotEmpty() || (it.title == "AI agents" && custom != null) }
    return LauncherLayout(sections, dock, custom)
}

@Composable
internal fun HomeHeader(
    openCount: Int, attention: Int, inlineAssistant: Boolean,
    onSearch: () -> Unit, onAssistant: () -> Unit, onOpen: (String) -> Unit, onWindows: () -> Unit, onActivity: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (inlineAssistant) {
            AskOrOpen(onAssistant, onOpen, Modifier.weight(1f).widthIn(max = 380.dp))
        } else {
            Row(Modifier.weight(1f).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                AssistantOrb(32)
                Text("Orion", style = OrionType.sheetTitle, color = OrionColors.label, maxLines = 1)
            }
        }
        HomeAction(OrionIcons.Search, "Search", onSearch)
        HomeAction(OrionIcons.Overview, if (openCount == 0) "Windows" else "Windows, $openCount open",
            onWindows, openCount)
        if (attention > 0 || inlineAssistant) {
            HomeAction(OrionIcons.Notifications, if (attention > 0) "Activity, $attention need you" else "Activity",
                onActivity, attention, OrionColors.needsYouText)
        }
    }
}

@Composable
private fun HomeAction(icon: ImageVector, label: String, action: () -> Unit, count: Int = 0,
                       countColor: Color = OrionColors.accentText) {
    Row(Modifier.height(44.dp).widthIn(min = 44.dp).clip(CircleShape)
        .background(Color.White.copy(alpha = .075f)).border(.5.dp, OrionColors.glassBorder, CircleShape)
        .clickable(role = Role.Button, onClick = action).semantics { contentDescription = label }
        .padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
        Icon(icon, null, Modifier.size(19.dp), tint = OrionColors.label)
        if (count > 0) Text(if (count > 99) "99+" else count.toString(),
            style = OrionType.rowTitle.copy(fontSize = 13.sp), color = countColor, maxLines = 1)
    }
}

@Composable
internal fun AskBar(onClick: () -> Unit, modifier: Modifier = Modifier, choose: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(22.dp)
    Row(modifier.height(48.dp).clip(shape)
        .background(Brush.horizontalGradient(listOf(Color(0xF0293552), Color(0xED23243F))))
        .border(1.dp, Brush.horizontalGradient(listOf(Color(0x8873D7FB), Color(0x559F9BFF))), shape)
        .clickable(role = Role.Button, onClick = onClick).padding(end = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.fillMaxHeight().then(if (choose == null) Modifier else Modifier.clickable(role = Role.Button, onClick = choose)
            .semantics { contentDescription = "Who does it: Orion" }).padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            AssistantOrb(25)
            if (choose != null) Icon(OrionIcons.ChevronDown, null, Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
        }
        Text("Ask Orion", Modifier.weight(1f), style = OrionType.rowTitle, color = OrionColors.label, maxLines = 1)
        Icon(OrionIcons.ChevronRight, null, Modifier.size(14.dp), tint = OrionColors.secondaryLabel)
    }
}

@Composable
internal fun HomeSectionTitle(title: String, custom: OsApp?, badge: Pair<Color, Int>?, open: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 34.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.semantics { heading() }, style = OrionType.rowTitle, color = Color(0xFFE4EAFF))
        Spacer(Modifier.weight(1f).height(.5.dp).background(OrionColors.glassBorder))
        if (custom != null) {
            Row(Modifier.heightIn(min = 44.dp).clip(OrionShapes.pill).clickable(role = Role.Button) { open(custom.id) }
                .padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppGlyph(custom, 20.dp)
                Text(custom.label, style = OrionType.secondary.copy(fontWeight = FontWeight.Medium),
                    color = OrionColors.label, maxLines = 1)
                if (badge != null) Text(badge.second.toString(), color = badge.first, style = OrionType.rowTitle)
                Icon(OrionIcons.ChevronRight, null, Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
            }
        }
    }
}

/** Where you left off, newest first. Work that is running or needs you comes first and says so on its card. */
@Composable
internal fun ResumeWindows(shell: ShellState, resume: (ShellWindow) -> Unit, allWindows: () -> Unit) {
    val recent = remember(shell.windows, shell.jobs) {
        shell.windows.filter { it.open && it.ui["min"] == "1" && it.type != WindowType.AgentApp }.map { window ->
            val job = shell.jobs.filter { it.windowId == window.id }.maxByOrNull { it.updatedAt }
            window to job?.state?.takeUnless { job.isOpenEndedSession && it == OrionJobState.Running }
        }.sortedBy { (_, state) -> when (state) { OrionJobState.NeedsYou -> 0; OrionJobState.Running -> 1; else -> 2 } }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        val slots = if (maxWidth >= 760.dp) 4 else if (maxWidth >= 480.dp) 3 else 2
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Continue", Modifier.weight(1f).semantics { heading() }, style = OrionType.rowTitle, color = Color(0xFFE4EAFF))
                if (recent.size > slots) Text("All windows", Modifier.clip(OrionShapes.control)
                    .clickable(role = Role.Button, onClick = allWindows).padding(horizontal = 6.dp, vertical = 11.dp),
                    style = OrionType.rowTitle.copy(fontSize = 13.sp), color = OrionColors.accentText)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.take(slots).forEach { (window, state) ->
                    Row(Modifier.weight(1f).heightIn(min = 60.dp)
                        .clip(OrionShapes.card).background(Color(0xD9172033))
                        .border(.5.dp, if (state == OrionJobState.NeedsYou) OrionColors.needsYou.copy(alpha = .6f) else Color.White.copy(alpha = .12f), OrionShapes.card)
                        .clickable(role = Role.Button, onClickLabel = "Continue") { resume(window) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppGlyph(appFor(window), 30.dp)
                        Column(Modifier.weight(1f)) {
                            val name = if (window.isSession) window.sessionTitle else windowShort(window)
                            Text(name,
                                style = OrionType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val note = when (state) {
                                OrionJobState.NeedsYou -> "Needs you"
                                OrionJobState.Running -> "Working"
                                OrionJobState.Failed -> "Failed"
                                else -> appFor(window).label.takeUnless { it == name || window.type == WindowType.Desktop }
                            }
                            if (note != null) Text(note, style = OrionType.secondary.copy(fontSize = 12.sp), color = when (state) {
                                OrionJobState.NeedsYou -> OrionColors.needsYouText
                                OrionJobState.Running -> OrionColors.accentText
                                OrionJobState.Failed -> OrionColors.failedText
                                else -> Color(0xFFB1BED3)
                            }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeDock(apps: List<OsApp>, badges: Map<String, Pair<Color, Int>>,
                      open: (String) -> Unit, windows: (OsApp) -> List<ShellWindow>, resume: (ShellWindow) -> Unit,
                      another: (OsApp) -> Unit, allWindows: () -> Unit, modifier: Modifier = Modifier) {
    val showWindows by rememberUpdatedState(allWindows)
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().clip(OrionShapes.menu).background(Color(0xE5172033))
            .border(.75.dp, Color.White.copy(alpha = .12f), OrionShapes.menu)
            // A swipe up from the dock shows everything that is open.
            .pointerInput(Unit) {
                var up = 0f
                detectVerticalDragGestures(onDragStart = { up = 0f }, onDragEnd = { if (up > 28.dp.toPx()) showWindows() }) { change, drag ->
                    change.consume(); up -= drag
                }
            }.padding(vertical = 5.dp)) {
            apps.forEach { app -> LauncherTile(app, 45.dp, badges[app.id], open, windows, resume, another, Modifier.weight(1f)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LauncherTile(app: OsApp, icon: Dp, badge: Pair<Color, Int>?, open: (String) -> Unit,
                          windows: (OsApp) -> List<ShellWindow>, resume: (ShellWindow) -> Unit, another: (OsApp) -> Unit,
                          modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press = animateFloatAsState(if (pressed) .92f else 1f, if (pressed) OrionMotion.enter(90) else OrionMotion.pop(), label = "Icon press")
    Box(modifier, contentAlignment = Alignment.TopCenter) {
    if (menu) OrionContextMenu(buildList {
        val shown = windows(app).take(5)
        shown.forEachIndexed { at, window ->
            add(OrionMenuAction(if (window.isSession) window.sessionTitle else windowShort(window), { resume(window) }, window.type.icon(),
                dividerAfter = at == shown.lastIndex))
        }
        val agent = com.legion.orion.rebuild.ui.Agent.entries.any { it.name == app.id }
        add(OrionMenuAction("Open", { open(app.id) }, OrionIcons.OpenWindow))
        if (agent) add(OrionMenuAction("New session in a folder", { another(app) }, OrionIcons.Add))
    }, { menu = false })
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).graphicsLayer { scaleX = press.value; scaleY = press.value }
        .combinedClickable(touch, null, role = Role.Button, onLongClickLabel = "Windows and actions", onLongClick = { menu = true }) { open(app.id) }
        .semantics(mergeDescendants = true) { contentDescription = app.label }.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            AppGlyph(app, icon)
            if (badge != null) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).height(18.dp).widthIn(min = 18.dp)
                    .background(badge.first, CircleShape).border(1.5.dp, Color.Black, CircleShape).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (badge.first == OrionColors.failed) "!" else badge.second.toString(),
                    style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = if (badge.first == OrionColors.failed) Color.White else Color.Black)
            }
        }
        Text(if (app.id == ANDROID_BLENDER_APP) "Blender" else app.label,
            style = OrionType.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium,
                shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = .85f), blurRadius = 5f)),
            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
    }
}
