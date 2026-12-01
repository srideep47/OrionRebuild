package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

@Composable
internal fun OsSwitcher(shell: ShellState, projects: List<Project>, preview: Pair<String, ImageBitmap>?,
                        open: (ShellWindow) -> Unit, menu: (ShellWindow) -> Unit, close: (ShellWindow) -> Unit,
                        closeGroup: (List<ShellWindow>) -> Unit, search: () -> Unit, launcher: () -> Unit,
                        split: (ShellWindow, ShellWindow) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val available = shell.openWindows
    val filters = projects.filter { p -> available.any { it.projectId == p.id } }
    val selectedId = selected?.takeIf { id -> filters.any { it.id == id } }
    val cards = available.filter { selectedId == null || it.projectId == selectedId }
    var pairing by rememberSaveable(selectedId) { mutableStateOf(false) }
    var firstId by rememberSaveable(selectedId) { mutableStateOf<String?>(null) }
    val first = cards.firstOrNull { it.id == firstId }
    val choosing = pairing && cards.size >= 2
    val bounds = remember(selectedId) { mutableMapOf<String, Rect>() }
    var dropId by remember(selectedId) { mutableStateOf<String?>(null) }
    val scroll = rememberLazyListState()
    LaunchedEffect(selectedId) { if (cards.isNotEmpty()) scroll.scrollToItem(0) }
    Column(Modifier.fillMaxSize()
        .padding(top = 22.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            ShellText(if (!choosing) "Open apps" else if (first == null) "Choose first app" else "Choose second app", Modifier.weight(1f), size = 24, bold = true, color = OrionColors.label)
            ShellText("${cards.size} open", size = 14)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProjectFilter("All", selectedId == null, null) { selected = null }
            filters.forEach { project ->
                ProjectFilter(project.name, selectedId == project.id, projects.tileColor(project.id)) { selected = project.id }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val height = (maxHeight - 44.dp).coerceIn(64.dp, 470.dp)
            if (cards.isEmpty()) {
                ShellText("No open apps", Modifier.align(Alignment.Center), size = 16)
            } else LazyRow(state = scroll, contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(cards, key = { it.id }) { window ->
                    val job = shell.jobFor(window)
                    DisposableEffect(window.id, bounds) { onDispose { bounds.remove(window.id) } }
                    Column(Modifier.width(236.dp).onGloballyPositioned { bounds[window.id] = it.boundsInRoot() }) {
                        Row(Modifier.fillMaxWidth().pointerInput(window.id, cards.map { it.id }) {
                            var point = Offset.Zero
                            detectDragGesturesAfterLongPress(
                                onDragStart = { at -> point = (bounds[window.id]?.topLeft ?: Offset.Zero) + at },
                                onDragCancel = { dropId = null },
                                onDragEnd = {
                                    val partner = cards.firstOrNull { it.id == dropId }
                                    dropId = null
                                    if (partner != null) split(window, partner)
                                },
                            ) { change, delta ->
                                change.consume()
                                point += delta
                                dropId = cards.firstOrNull { it.id != window.id && bounds[it.id]?.contains(point) == true }?.id
                            }
                        }.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(28.dp).background(OrionColors.surface2, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                val provider = window.ui["provider"]
                                if (provider != null) ShellText(agentMonogram(provider), size = 11, bold = true, color = OrionColors.label)
                                else Icon(window.type.icon(), null, Modifier.size(18.dp), tint = OrionColors.label)
                            }
                            ShellText(window.displayTitle, Modifier.weight(1f), size = 14, bold = true, color = OrionColors.label)
                            ShellText(projects.nameOf(window.projectId), Modifier.widthIn(max = 78.dp), size = 12)
                        }
                        SwitcherCard(window, job, preview?.takeIf { it.first == window.id }?.second,
                            Modifier.fillMaxWidth().height(height).then(if ((choosing && first?.id == window.id) || dropId == window.id)
                                Modifier.border(2.dp, OrionColors.accent, RoundedCornerShape(30.dp)) else Modifier),
                            {
                                if (!choosing) open(window)
                                else if (first == null || first.id == window.id) firstId = window.id
                                else split(first, window)
                            }, { menu(window) }, { close(window) })
                    }
                }
            }
        }
        if (cards.isNotEmpty() && !choosing) ShellText("Swipe a card up to close it. Work keeps running.",
            Modifier.align(Alignment.CenterHorizontally), size = 12)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            if (cards.size >= 2) PillButton(if (choosing) "Cancel split" else "Split screen", {
                pairing = !choosing
                firstId = null
            })
            if (!choosing) PillButton("Search", search)
            if (!choosing) PillButton("Open app", launcher)
            if (!choosing && cards.isNotEmpty()) PillButton("Close all", { closeGroup(cards) })
        }
    }
}

@Composable
private fun ProjectFilter(label: String, active: Boolean, dot: Color?, choose: () -> Unit) {
    Row(Modifier.height(34.dp).clip(CircleShape).background(if (active) Color.White else OrionColors.surface2)
        .clickable(role = Role.Tab, onClick = choose).semantics { selected = active }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot != null) Spacer(Modifier.size(8.dp).background(dot, CircleShape))
        ShellText(label, size = 14, color = if (active) Color.Black else Color.White, bold = true)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwitcherCard(window: ShellWindow, job: ShellJob?, preview: ImageBitmap?, modifier: Modifier,
                         open: () -> Unit, menu: () -> Unit, close: () -> Unit) {
    val closeLatest by rememberUpdatedState(close)
    Box(modifier.clip(RoundedCornerShape(30.dp)).background(OrionColors.surface1)
        .combinedClickable(role = Role.Button, onClickLabel = "Open app", onClick = open, onLongClickLabel = "Window actions", onLongClick = menu)
        .semantics {
            contentDescription = window.displayTitle
            customActions = listOf(CustomAccessibilityAction("Close window") { close(); true })
        }.pointerInput(window.id) {
            var dy = 0f
            detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy < -48.dp.toPx()) closeLatest() }) { point, distance ->
                dy += distance
                point.consume()
            }
        }) {
        if (preview != null) Image(preview, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (job != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusGlyph(job.state, size = 14.dp)
                    ShellText(job.state.label, size = 12, bold = true)
                }
                if (job.summary.isNotBlank()) ShellText(job.summary, size = 13, lines = 8, color = OrionColors.label)
            } else {
                val location = listOf("document", "directory", "url", "path").firstNotNullOfOrNull { window.ui[it]?.takeIf(String::isNotBlank) }
                ShellText(location ?: "No preview available", size = 13, lines = 6)
            }
        }
    }
}
