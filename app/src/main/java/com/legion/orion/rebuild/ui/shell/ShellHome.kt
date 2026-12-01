package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ShellHome(
    state: WorkspaceUiState, shell: ShellState, thumbnail: ImageBitmap?, launch: LaunchTool,
    onProject: (String?) -> Unit, newProject: () -> Unit, onOverview: (Boolean) -> Unit,
    attention: (Int) -> Unit, recover: () -> Unit, open: (ShellWindow) -> Unit,
    showJob: (ShellJob) -> Unit, approve: (ShellJob) -> Unit,
) {
    val projects = state.projects
    val last = shell.openWindows.firstOrNull()
    val activeJobs = shell.jobs.filter { it.active }
    val requests = shell.attention
    val interrupted = shell.jobs.count { it.state == OrionJobState.Interrupted && !it.seen }
    Column(Modifier.fillMaxSize().background(OrionColors.bg).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())).uppercase(Locale.getDefault()),
                        style = OrionType.section)
                    Text("Home", style = OrionType.largeTitle.copy(fontSize = 32.sp))
                }
                ShellIcon(OrionIcons.Settings, "Settings", { launch(WindowType.Settings, null, null, false) },
                    fill = OrionColors.surface1, corner = 22.dp)
            }
            if (interrupted > 0) ListCard {
                OrionRow("Recover interrupted jobs", value = interrupted.toString(), onClick = recover,
                    leading = { StatusGlyph(OrionJobState.Interrupted) })
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(OrionColors.surface1)
                .padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusGlyph(OrionJobState.NeedsYou, size = 15.dp)
                    ShellText("Needs you · ${requests.size}", Modifier.weight(1f), color = OrionColors.label, bold = true)
                    ShellAction("See all") { attention(0) }
                }
                if (requests.isEmpty()) ShellText("No jobs need attention", Modifier.padding(bottom = 8.dp))
                requests.take(3).forEach { job ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusGlyph(job.state, size = 18.dp)
                        Column(Modifier.weight(1f).clickable { showJob(job) }) {
                            ShellText(job.title, size = 15, bold = true, color = OrionColors.label)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                ProjectMark(projects, job.projectId, TileSize.Mini)
                                ShellText(listOf(job.summary.ifBlank { projects.nameOf(job.projectId) }, job.age())
                                    .joinToString(" · "), size = 12)
                            }
                        }
                        val approval = job.state == OrionJobState.NeedsYou && job.input == JobInput.Approval
                        PillButton(if (approval) "Allow" else "Open", { if (approval) approve(job) else showJob(job) },
                            style = if (approval) PillStyle.Primary else PillStyle.Neutral)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).height(150.dp).clip(RoundedCornerShape(22.dp))
                    .background(OrionColors.surface1).clickable { if (last != null) open(last) else onProject(null) }.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("CONTINUE", style = OrionType.section.copy(fontSize = 12.sp))
                    Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(OrionColors.surface2), contentAlignment = Alignment.Center) {
                        if (thumbnail != null && last != null) Image(thumbnail, "Last window preview", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Icon(last?.type?.icon() ?: OrionIcons.Add, null, Modifier.size(27.dp), tint = OrionColors.secondaryLabel)
                    }
                    ShellText(last?.displayTitle ?: "Open a window", color = OrionColors.label, size = 14, bold = true)
                }
                Column(Modifier.weight(1f).height(150.dp).clip(RoundedCornerShape(22.dp))
                    .background(OrionColors.surface1).clickable { attention(1) }.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("RUNNING", style = OrionType.section.copy(fontSize = 12.sp))
                    if (activeJobs.isEmpty()) {
                        Spacer(Modifier.weight(1f))
                        ShellText("Nothing running", size = 17, bold = true, color = OrionColors.label)
                        ShellText("Builds, agents and servers you start keep running here.", size = 12, lines = 3)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(activeJobs.size.toString(), style = OrionType.largeTitle.copy(fontSize = 34.sp))
                            ShellText(if (activeJobs.size == 1) "job" else "jobs")
                        }
                        activeJobs.groupingBy { it.kind }.eachCount().entries.take(3).forEach { (kind, count) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(7.dp).background(OrionColors.running, RoundedCornerShape(4.dp)))
                                ShellText("$count ${kind.plural(count)}", size = 13, color = OrionColors.label)
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                ShellText("Projects", Modifier.weight(1f), size = 17, bold = true, color = OrionColors.label)
                ShellAction("All") { launch(WindowType.Projects, null, null, false) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tileWidth = ((maxWidth - 24.dp) / 4).coerceAtLeast(64.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    projects.forEach { p ->
                        Column(Modifier.width(tileWidth).clickable(role = Role.Button) { onProject(p.id) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box {
                                ProjectMark(projects, p.id, TileSize.Home)
                                val count = shell.jobs.count { it.projectId == p.id && it.unresolved }
                                if (count > 0) Badge(count, Modifier.align(Alignment.TopEnd).offset(5.dp, (-4).dp), OrionColors.needsYou)
                            }
                            ShellText(p.name, size = 12, color = OrionColors.label)
                        }
                    }
                    Column(Modifier.width(tileWidth).clickable(role = Role.Button, onClick = newProject), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(62.dp).background(OrionColors.surface1, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                            Icon(OrionIcons.Add, null, Modifier.size(28.dp), tint = OrionColors.accent)
                        }
                        ShellText("New", Modifier.padding(top = 6.dp), color = OrionColors.label, size = 12)
                    }
                }
            }
            ShellText("Pinned", Modifier.padding(horizontal = 6.dp), size = 17, bold = true, color = OrionColors.label)
            val pinned = shell.windows.filter { it.pinned }
            if (pinned.isEmpty()) ShellText("No pinned windows", Modifier.padding(horizontal = 6.dp))
            else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pinned.forEach { w ->
                    PillButton(w.displayTitle, { open(w) }, leading = { ProjectMark(projects, w.projectId, TileSize.Mini) })
                }
            }
        }
        // A landscape phone has about 400 dp of height. Search and the dock share one bar there so the
        // content above keeps most of the screen.
        val short = LocalConfiguration.current.screenHeightDp < 480
        val search = @Composable { modifier: Modifier ->
            Row(modifier.height(46.dp).clip(RoundedCornerShape(14.dp)).background(OrionColors.surface1)
                .clickable(role = Role.Button) { onOverview(true) }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(OrionIcons.Search, null, Modifier.size(17.dp), tint = OrionColors.secondaryLabel)
                ShellText("Search windows, files, commands", size = 15)
            }
        }
        if (short) {
            Row(Modifier.fillMaxWidth().height(64.dp).background(OrionColors.glass, RoundedCornerShape(22.dp))
                .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                search(Modifier.weight(1f))
                HomeDock(state, shell, launch, onOverview, Modifier.widthIn(max = 380.dp).weight(1f), 48.dp)
            }
        } else {
            search(Modifier.fillMaxWidth())
            HomeDock(state, shell, launch, onOverview, Modifier.fillMaxWidth().height(76.dp)
                .background(OrionColors.glass, RoundedCornerShape(26.dp)).padding(horizontal = 8.dp), 54.dp)
        }
    }
}

@Composable
private fun HomeDock(state: WorkspaceUiState, shell: ShellState, launch: LaunchTool, onOverview: (Boolean) -> Unit,
                     modifier: Modifier, tile: Dp) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
        val pid = state.selected?.id
        listOf("Claude Code" to "CC", "Codex" to "CX", "Terminal" to ">_", "Browser" to "", "Files" to "", "All windows" to "").forEach { (name, mono) ->
            val type = when (name) {
                "Claude Code","Codex" -> WindowType.Agent
                "Terminal" -> WindowType.Terminal
                "Browser" -> WindowType.Browser
                else -> WindowType.Files
            }
            val overview = name == "All windows"
            Box(Modifier.weight(1f).padding(horizontal = 2.dp).widthIn(max = tile), contentAlignment = Alignment.Center) {
                Box(Modifier.sizeIn(maxWidth = tile, maxHeight = tile).aspectRatio(1f)
                    .clip(RoundedCornerShape(15.dp)).background(if (overview) OrionColors.accent else OrionColors.surface3)
                    .clickable(role = Role.Button) {
                        if (overview) onOverview(false) else launch(type, pid, if (mono == "CC") "Claude" else if (mono == "CX") "Codex" else null, false)
                    }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                    if (mono.isNotEmpty()) Text(mono, style = OrionType.rowTitle.copy(fontWeight = FontWeight.Bold))
                    else Icon(if (overview) OrionIcons.Overview else type.icon(), null, Modifier.size(25.dp), tint = OrionColors.label)
                }
                if (overview && shell.openWindows.isNotEmpty()) Badge(shell.openWindows.size, Modifier.align(Alignment.TopEnd).offset(1.dp, (-3).dp), Color.White)
            }
        }
    }
}

private fun JobKind.plural(count: Int): String {
    val one = when (this) {
        JobKind.Terminal -> "terminal"; JobKind.Agent -> "agent"; JobKind.Build -> "build"
        JobKind.Server -> "dev server"; JobKind.Vm -> "VM"; JobKind.Package -> "install"; JobKind.Task -> "task"
    }
    return if (count == 1) one else one + "s"
}

@Composable
private fun Badge(count: Int, modifier: Modifier, color: Color) {
    Box(modifier.height(22.dp).widthIn(min = 22.dp).background(color, OrionShapes.pill)
        .border(2.dp, Color.Black, OrionShapes.pill).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        ShellText(count.toString(), size = 12, color = Color.Black, bold = true)
    }
}
