package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun ShellOverview(shell: ShellState, projects: List<Project>, focusSearch: Boolean,
                          open: (ShellWindow) -> Unit, menu: (ShellWindow) -> Unit,
                          launch: () -> Unit, done: () -> Unit, readJobLog: (ShellJob) -> String) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var grouped by rememberSaveable { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusSearch) { if (focusSearch) focus.requestFocus() }
    val linked = remember(shell.jobs) { shell.jobs.groupBy { it.windowId } }
    val candidates = shell.windows.filter { it.open || linked[it.id].orEmpty().any { j -> j.active } }
    val needle = query.trim()
    val currentLogReader by rememberUpdatedState(readJobLog)
    var logMatches by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(needle, shell.jobs.map { it.id to it.updatedAt }) {
        logMatches = emptySet()
        if (needle.isNotEmpty()) {
            delay(200)
            logMatches = withContext(Dispatchers.IO) {
                shell.jobs.filter { currentLogReader(it).contains(needle, ignoreCase = true) }.map { it.windowId }.toSet()
            }
        }
    }
    fun matches(w: ShellWindow, f: String) = when (f) {
        "All" -> true
        "Needs you" -> linked[w.id].orEmpty().any { it.unresolved }
        "Running" -> linked[w.id].orEmpty().any { it.active }
        else -> w.type.label == f
    }
    val selected = candidates.filter { w -> matches(w, filter) && (needle.isEmpty() || w.id in logMatches ||
        sequenceOf(w.title, w.displayTitle, w.type.label, projects.nameOf(w.projectId))
            .plus(sequenceOf("path", "document", "directory", "url", "provider").mapNotNull(w.ui::get))
            .plus(linked[w.id].orEmpty().asSequence().flatMap { sequenceOf(it.title, it.summary) }).any { it.contains(needle, true) }) }
    // Two cards across on a portrait phone, more when the screen is wide (landscape, tablet, desk).
    val width = LocalConfiguration.current.screenWidthDp
    val columns = if (width >= 1000) 4 else if (width >= 600) 3 else 2
    val groups = selected.groupBy { if (!it.open) "Background" else if (grouped) it.projectId.orEmpty() else "Recent" }
    Column(Modifier.fillMaxSize().background(OrionColors.bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Windows", style = OrionType.largeTitle)
                ShellText(buildList {
                    add("${shell.openWindows.size} open")
                    add("${shell.jobs.count { it.active }} running")
                    if (shell.needsYouCount > 0) add("${shell.needsYouCount} need you")
                    if (shell.failedCount > 0) add("${shell.failedCount} failed")
                }.joinToString(" · "))
            }
            ShellAction(if (grouped) "By project" else "Recent") { grouped = !grouped }
            ShellIcon(OrionIcons.Add, "Open launcher", launch, fill = Color.Transparent)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (groups.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(vertical = 46.dp), contentAlignment = Alignment.Center) {
                    if (candidates.isEmpty()) PillButton("Open a window", launch, style = PillStyle.Primary)
                    else ShellText("No windows match")
                }
            }
            groups.entries.sortedBy { it.key == "Background" }.forEach { (group, windows) ->
                item(key = "header-$group") {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (group != "Background" && grouped) ProjectMark(projects, group, TileSize.Overview)
                        ShellText(if (group in listOf("Background","Recent")) group else projects.nameOf(group),
                            Modifier.weight(1f), size = 16, color = OrionColors.label, bold = true)
                        ShellText("${windows.size}")
                    }
                }
                val cards = if (grouped) windows.sortedBy { shell.jobFor(it)?.priority ?: 5 } else windows
                items(cards.chunked(columns), key = { it.first().id }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { w -> WindowCard(w, shell.jobFor(w), w.id == shell.activeId, Modifier.weight(1f), { open(w) }, { menu(w) }) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(OrionColors.surface1).padding(vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val filters = listOf("All","Needs you","Running") + candidates.map { it.type.label }.distinct()
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEach { f ->
                    val isSelected = f == filter
                    Box(Modifier.clip(OrionShapes.pill).clickable(role = Role.Button) { filter = f }
                        .height(34.dp).background(if (isSelected) OrionColors.label else OrionColors.surface2)
                        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        ShellText("$f  ${candidates.count { matches(it, f) }}", color = if (isSelected) Color.Black else OrionColors.label, bold = true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchBox(query, { query = it }, "Search windows, files, logs", Modifier.weight(1f).focusRequester(focus))
                Box(Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(OrionColors.surface2)
                    .clickable(role = Role.Button, onClick = done).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    ShellText("Done", color = OrionColors.label, size = 15, bold = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WindowCard(w: ShellWindow, job: ShellJob?, current: Boolean, modifier: Modifier, open: () -> Unit, menu: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val ring = when (job?.state) {
        OrionJobState.Failed -> OrionColors.failed
        OrionJobState.NeedsYou -> OrionColors.needsYou
        else -> null
    }
    Column(modifier.height(92.dp).clip(shape).background(OrionColors.surface1)
        .then(if (ring != null) Modifier.border(1.5.dp, ring.copy(alpha = .7f), shape) else Modifier)
        .combinedClickable(role = Role.Button, onClick = open, onLongClickLabel = "Window actions", onLongClick = menu)
        .padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(22.dp).background(OrionColors.surface3, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                if (w.type == WindowType.Terminal) ShellText(">_", size = 10, bold = true, color = OrionColors.label)
                else if (w.type == WindowType.Agent && w.ui["provider"] != null) ShellText(agentMonogram(w.ui["provider"].orEmpty()), size = 9, bold = true, color = OrionColors.label)
                else Icon(w.type.icon(), null, Modifier.size(14.dp), tint = OrionColors.label)
            }
            ShellText(w.displayTitle, Modifier.weight(1f), size = 14, bold = true, color = OrionColors.label)
            if (job != null) StatusGlyph(job.state, size = 14.dp)
        }
        // "Completed" and "Running" repeat the status line below, so show what the window holds instead.
        val summary = job?.summary?.takeIf { it.isNotBlank() && it != "Completed" && it != "Running" } ?: when (w.type) {
            WindowType.Files -> w.ui["directory"].orEmpty().ifEmpty { "Project root" }
            WindowType.Editor -> w.ui["document"].orEmpty().ifEmpty { "Choose a file" }
            WindowType.Browser, WindowType.Preview -> w.ui["url"].orEmpty().ifEmpty { "No page open" }
            else -> null
        }
        if (summary != null) ShellText(summary, size = 12)
        Spacer(Modifier.weight(1f))
        val note = when {
            !w.open -> "Background"
            current -> "You were here"
            job != null -> job.state.label + " · " + job.age()
            w.pinned -> "Pinned"
            else -> null
        }
        if (note != null) ShellText(note, size = 11)
    }
}
