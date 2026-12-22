package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID

/** What can open inside a project. Everything here already knows the folder, so nothing asks again. */
internal val spaceApps = listOf("Claude", "Codex", "Grok", "Antigravity", "terminal", "files", "editor", "browser", "git", "build")

/** Opens an app in one space. */
@Composable
internal fun OpenInSpaceSheet(space: Space, open: (OsApp) -> Unit, otherApps: () -> Unit, dismiss: () -> Unit) {
    OrionSheet("Open in ${space.name}", dismiss) {
        val apps = osApps.filter { it.id in spaceApps }.sortedBy { spaceApps.indexOf(it.id) }
        apps.chunked(5).forEach { line ->
            Row(Modifier.fillMaxWidth()) {
                line.forEach { app -> Box(Modifier.weight(1f)) { AppTile(app, 48.dp, null, { open(app) }, null) } }
                repeat(5 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        SheetRow(OrionIcons.Search, "Another app or space", onClick = otherApps)
    }
}

/** All of Orion from inside a session. Tools open in the session's own project where they can. */
@Composable
internal fun SessionAppsSheet(apps: List<OsApp>, open: (OsApp) -> Unit, dismiss: () -> Unit) {
    OrionSheet("Apps", dismiss) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            apps.chunked(4).forEach { line ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    line.forEach { app -> Box(Modifier.weight(1f)) { AppTile(app, 48.dp, null, { open(app) }, null) } }
                    repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** One app: its open windows, then the spaces it can start in. */
@Composable
internal fun AppSheet(app: OsApp, windows: List<ShellWindow>, spaces: List<Space>, title: (ShellWindow) -> String,
                      focus: (ShellWindow) -> Unit, startIn: (Space) -> Unit, newSpace: () -> Unit, dismiss: () -> Unit) {
    OrionSheet(app.label, dismiss) {
        LazyColumn(Modifier.heightIn(max = 480.dp)) {
            if (windows.isNotEmpty()) {
                item { SheetHeading("Open now") }
                items(windows, key = { it.id }) { window ->
                    val space = spaces.firstOrNull { it.id == window.spaceId }
                    Row(Modifier.fillMaxWidth().clip(OrionShapes.control).clickable(role = Role.Button) { focus(window) }
                        .heightIn(min = 54.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppGlyph(appFor(window), 34.dp)
                        Column(Modifier.weight(1f)) {
                            Text(title(window), style = OrionType.body.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (space != null) Text(space.name, style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1)
                        }
                    }
                }
            }
            item { SheetHeading("Start in") }
            items(spaces.filter { it.id != DRIVE_ID }, key = { "start:" + it.id }) { space -> StartRow(space) { startIn(space) } }
            item { SheetRow(OrionIcons.Add, "New project", onClick = newSpace) }
            spaces.firstOrNull { it.id == DRIVE_ID }?.let { drive -> item { StartRow(drive, "The whole drive") { startIn(drive) } } }
        }
    }
}

@Composable
private fun StartRow(space: Space, label: String = space.name, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(OrionShapes.control).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 54.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SpaceTile(space, 34.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = OrionType.body.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(space.path, style = OrionType.code.copy(fontSize = 11.5.sp, lineHeight = 15.sp), color = OrionColors.secondaryLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal class WindowSheetActions(
    val mode: (String) -> Unit,
    val swap: () -> Unit,
    val beside: (ShellWindow) -> Unit,
    val another: () -> Unit,
    val agents: (() -> Unit)?,
    val ask: () -> Unit,
    val pin: () -> Unit,
    val minimize: () -> Unit,
    val close: () -> Unit,
)

/** Everything a title bar used to hold, in reach of the thumb. */
@Composable
internal fun WindowSheet(window: ShellWindow, title: String, spaceName: String, split: Boolean, stacked: Boolean, compact: Boolean,
                         candidates: List<ShellWindow>, name: (ShellWindow) -> String, actions: WindowSheetActions, dismiss: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    OrionSheet(title, dismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppGlyph(appFor(window), 38.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = OrionType.sheetTitle.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(spaceName, style = OrionType.secondary, maxLines = 1)
            }
        }
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val mode = window.desktopMode(compact)
                LayoutChoice(LayoutShape.Full, "Full", mode == "max", Modifier.weight(1f)) { actions.mode("max") }
                LayoutChoice(if (stacked) LayoutShape.Top else LayoutShape.Left, if (stacked) "Top" else "Left", split && mode == "left", Modifier.weight(1f)) { actions.mode("left") }
                LayoutChoice(if (stacked) LayoutShape.Bottom else LayoutShape.Right, if (stacked) "Bottom" else "Right", split && mode == "right", Modifier.weight(1f)) { actions.mode("right") }
                LayoutChoice(LayoutShape.Float, "Float", mode == "float", Modifier.weight(1f)) { actions.mode("float") }
            }
            Spacer(Modifier.height(8.dp))
            if (split) SheetRow(OrionIcons.Swap, "Swap panes", onClick = actions.swap)
            if (choosing) {
                SheetHeading("Open beside")
                candidates.take(8).forEach { other ->
                    Row(Modifier.fillMaxWidth().clip(OrionShapes.control).clickable(role = Role.Button) { actions.beside(other) }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppGlyph(appFor(other), 28.dp)
                        Text(name(other), style = OrionType.body.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (!choosing) {
                if (candidates.isNotEmpty()) SheetRow(OrionIcons.Split, "Open beside…") { choosing = true }
                SheetRow(OrionIcons.Add, "Another window like this", onClick = actions.another)
                if (more) {
                    actions.agents?.let { SheetRow(OrionIcons.AgentTools, "Agents in this space", onClick = it) }
                    SheetRow(OrionIcons.AgentOrion, "Ask Orion about this", onClick = actions.ask)
                    SheetRow(OrionIcons.Pin, if (window.pinned) "Unpin" else "Pin", onClick = actions.pin)
                } else SheetRow(OrionIcons.More, "More") { more = true }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton("Minimise", OrionColors.label, Modifier.weight(1f), actions.minimize)
                SheetButton("Close", OrionColors.failedText, Modifier.weight(1f), actions.close)
            }
        }
    }
}

private enum class LayoutShape { Full, Top, Bottom, Left, Right, Float }

@Composable
private fun LayoutChoice(shape: LayoutShape, label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(OrionShapes.control).background(if (chosen) OrionColors.accentFill else OrionColors.surface2)
        .clickable(role = Role.RadioButton, onClick = onClick).padding(vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val ink = if (chosen) OrionColors.onAccent else OrionColors.label
        Canvas(Modifier.size(22.dp, 20.dp)) {
            // A tiny screen with the window's place filled in.
            val line = 1.5.dp.toPx()
            val round = CornerRadius(4.dp.toPx())
            drawRoundRect(ink.copy(alpha = .55f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round, style = Stroke(line))
            val gap = 4.dp.toPx()
            val w = size.width - gap * 2
            val h = size.height - gap * 2
            val (at, area) = when (shape) {
                LayoutShape.Full -> Offset(gap, gap) to Size(w, h)
                LayoutShape.Top -> Offset(gap, gap) to Size(w, h * .45f)
                LayoutShape.Bottom -> Offset(gap, gap + h * .55f) to Size(w, h * .45f)
                LayoutShape.Left -> Offset(gap, gap) to Size(w * .45f, h)
                LayoutShape.Right -> Offset(gap + w * .55f, gap) to Size(w * .45f, h)
                LayoutShape.Float -> Offset(gap + w * .2f, gap + h * .2f) to Size(w * .6f, h * .6f)
            }
            drawRoundRect(ink, at, area, CornerRadius(1.5.dp.toPx()))
        }
        Text(label, style = OrionType.body.copy(fontSize = 12.5.sp), color = ink, maxLines = 1)
    }
}

@Composable
internal fun SheetHeading(text: String) = Text(text, Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp), style = OrionType.section)

@Composable
internal fun SheetRow(icon: ImageVector, label: String, detail: String? = null, ink: Color = OrionColors.label, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(OrionShapes.control).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(18.dp), tint = ink) }
        Column(Modifier.weight(1f)) {
            Text(label, style = OrionType.body.copy(fontSize = 15.sp), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun SheetButton(label: String, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(46.dp).clip(OrionShapes.control).background(OrionColors.surface2).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(label, style = OrionType.rowTitle, color = ink, textAlign = TextAlign.Center)
    }
}
