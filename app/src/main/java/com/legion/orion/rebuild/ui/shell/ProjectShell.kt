package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Orion v3: Home → Project → Tool (docs/ui-design/v3).
 * Every project shows the same header and the same five tabs. Each tab is backed by the existing tool window,
 * so jobs, persistence and recovery keep working unchanged.
 */

internal enum class ProjectTab(val label: String, val icon: () -> ImageVector, val types: Set<WindowType>, val opens: WindowType) {
    Chat("Chat", { OrionIcons.Chat }, setOf(WindowType.Agent), WindowType.Agent),
    Files("Files", { OrionIcons.Folder }, setOf(WindowType.Files, WindowType.Editor), WindowType.Files),
    Terminal("Terminal", { OrionIcons.Terminal }, setOf(WindowType.Terminal), WindowType.Terminal),
    Changes("Changes", { OrionIcons.Changes }, setOf(WindowType.Git), WindowType.Git),
    Run("Run", { OrionIcons.Play }, setOf(WindowType.Build, WindowType.Preview, WindowType.Browser), WindowType.Build),
}

internal fun WindowType.projectTab(): ProjectTab? = ProjectTab.entries.firstOrNull { this in it.types }

/** True inside the v3 project frame, where the frame already names the project and the tool. */
internal val LocalProjectFrame = compositionLocalOf { false }

/** Shell actions a tool can trigger from inside the project frame. */
internal class ProjectActions(val pickAgent: () -> Unit)
internal val LocalProjectActions = staticCompositionLocalOf<ProjectActions?> { null }

internal data class ProjectStatus(val text: String, val color: Color, val job: ShellJob?, val needsYou: Boolean)

/** One plain sentence for what is happening in a project, most urgent first. */
internal fun ShellState.statusOf(projectId: String?): ProjectStatus {
    val own = jobs.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }
    own.firstOrNull { it.state == OrionJobState.NeedsYou }?.let { job ->
        val ask = job.summary.ifBlank { "is waiting for you" }
        return ProjectStatus("${job.title.agentName()}: $ask", OrionColors.needsYou, job, true)
    }
    own.firstOrNull { it.state == OrionJobState.Failed && !it.seen }?.let { job ->
        return ProjectStatus("${job.title.agentName()} failed" + job.summary.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
            OrionColors.failed, job, false)
    }
    own.firstOrNull { it.state == OrionJobState.Running }?.let { job ->
        val more = own.count { it.state == OrionJobState.Running } - 1
        val text = if (job.summary.isNotBlank()) "${job.title.agentName()} · ${job.summary}" else "${job.title.agentName()} is working"
        return ProjectStatus(text + if (more > 0) " · +$more" else "", OrionColors.running, job, false)
    }
    own.firstOrNull { it.state == OrionJobState.Interrupted && !it.seen }?.let { job ->
        return ProjectStatus("${job.title.agentName()} stopped when Orion closed", OrionColors.interrupted, job, false)
    }
    own.firstOrNull { it.state == OrionJobState.Finished }?.let { job ->
        return ProjectStatus("${job.title.agentName()} finished", OrionColors.finished, job, false)
    }
    return ProjectStatus("Ready", OrionColors.secondaryLabel, null, false)
}

private fun String.agentName() = removeSuffix(" CLI")

// ---------------------------------------------------------------------------------------------
// Project frame

@Composable
internal fun ProjectHeader(projectName: String, status: ProjectStatus?, onHome: () -> Unit, onMore: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(96.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onHome)
            .semantics { contentDescription = "Back to Home" }.padding(start = 2.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(OrionIcons.Back, null, Modifier.size(24.dp), tint = OrionColors.accent)
            Text("Home", style = OrionType.body.copy(fontSize = 17.sp), color = OrionColors.accent, maxLines = 1)
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(projectName, style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.label,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(status.text, style = OrionType.body.copy(fontSize = 12.sp),
                color = if (status.needsYou) OrionColors.needsYouText else OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.width(96.dp), contentAlignment = Alignment.CenterEnd) {
            if (onMore != null) Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onMore)
                .semantics { contentDescription = "More" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(26.dp).border(1.6.dp, OrionColors.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.More, null, Modifier.size(16.dp), tint = OrionColors.accent)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectTabBar(current: Set<ProjectTab>, changes: Boolean, onTab: (ProjectTab) -> Unit, onHold: (ProjectTab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF161618))) {
        Spacer(Modifier.fillMaxWidth().height(.5.dp).background(OrionColors.separator))
        Row(Modifier.fillMaxWidth().height(58.dp)) {
            ProjectTab.entries.forEach { tab ->
                val on = tab in current
                val tint = if (on) OrionColors.accent else OrionColors.secondaryLabel
                Column(Modifier.weight(1f).fillMaxHeight()
                    .combinedClickable(role = Role.Tab, onClick = { onTab(tab) }, onLongClick = { onHold(tab) },
                        onLongClickLabel = "Open beside")
                    .semantics { contentDescription = tab.label + if (on) ", selected" else "" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box {
                        Icon(tab.icon(), null, Modifier.size(24.dp), tint = tint)
                        if (tab == ProjectTab.Changes && changes) Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-2).dp)
                            .size(8.dp).background(OrionColors.needsYou, CircleShape))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(tab.label, style = OrionType.body.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium), color = tint, maxLines = 1)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Home

@Composable
internal fun V3Home(
    projects: List<Project>, shell: ShellState, openProject: (Project) -> Unit, newProject: () -> Unit,
    activity: () -> Unit, assistant: () -> Unit, showJob: (ShellJob) -> Unit, recover: () -> Unit,
    dismissInterrupted: () -> Unit, files: () -> Unit, store: () -> Unit, linux: () -> Unit, settings: () -> Unit,
) {
    val attention = shell.attention.size
    val interrupted = shell.jobs.count { it.state == OrionJobState.Interrupted && !it.seen }
    // Most recently touched projects first, so the one you were working in is on top.
    val order = projects.sortedByDescending { p -> shell.jobs.filter { it.projectId == p.id }.maxOfOrNull { it.updatedAt } ?: 0L }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = if (maxWidth > 640.dp) 600.dp else maxWidth
        Column(Modifier.align(Alignment.TopCenter).width(width).fillMaxHeight().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())),
                        style = OrionType.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.secondaryLabel)
                    Text("Orion", Modifier.semantics { heading() }, style = OrionType.largeTitle.copy(fontSize = 32.sp), color = OrionColors.label)
                }
                RoundButton(if (attention > 0) "Activity, $attention need you" else "Activity", activity, badge = attention) {
                    Icon(OrionIcons.Notifications, null, Modifier.size(20.dp), tint = OrionColors.label)
                }
                RoundButton("Settings", settings) {
                    Icon(painterResource(R.drawable.os_home_settings), null, Modifier.size(20.dp), tint = OrionColors.label)
                }
            }
            Row(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).background(OrionColors.surface1)
                .clickable(role = Role.Button, onClick = assistant).semantics { contentDescription = "Ask Orion" }
                .padding(start = 10.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AssistantOrb(30)
                Text("Ask Orion…", Modifier.weight(1f), style = OrionType.body.copy(fontSize = 16.sp), color = OrionColors.secondaryLabel)
                Icon(painterResource(R.drawable.os_home_mic), null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
            }
            if (interrupted > 0) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(OrionColors.surface1).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (interrupted == 1) "1 session stopped when Orion closed" else "$interrupted sessions stopped when Orion closed",
                        style = OrionType.rowTitle.copy(fontSize = 15.sp), color = OrionColors.label)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Restart…", recover, style = PillStyle.Primary)
                        PillButton("Dismiss", dismissInterrupted)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Projects", Modifier.weight(1f).semantics { heading() }, style = OrionType.rowTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    color = OrionColors.label)
                Text("+ New", Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = newProject)
                    .semantics { contentDescription = "New project" }.padding(horizontal = 8.dp, vertical = 8.dp),
                    style = OrionType.rowTitle.copy(fontSize = 15.sp), color = OrionColors.accent)
            }
            if (projects.isEmpty()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(OrionColors.surface1)
                    .clickable(role = Role.Button, onClick = newProject).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Start your first project", style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label)
                    Text("Describe an app, clone a repository or start with an empty folder.", style = OrionType.secondary.copy(fontSize = 14.sp))
                }
            }
            order.forEach { project ->
                ProjectCard(project, projects.tileColor(project.id), shell.statusOf(project.id), { openProject(project) }, showJob)
            }
            Text("Apps", Modifier.semantics { heading() }, style = OrionType.rowTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = OrionColors.label)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppIcon("Files", Color(0xFF36A3FF), Color(0xFF0A6CFF), R.drawable.os_home_files, files, Modifier.weight(1f))
                AppIcon("App Store", Color(0xFF36A3FF), Color(0xFF0A6CFF), R.drawable.os_home_store, store, Modifier.weight(1f))
                AppIcon("Linux apps", Color(0xFFFF8A50), Color(0xFFE95420), null, linux, Modifier.weight(1f), OrionIcons.LinuxDesktop)
                AppIcon("Settings", Color(0xFF8E8E93), Color(0xFF5A5A5F), R.drawable.os_home_settings, settings, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ProjectCard(project: Project, color: Color, status: ProjectStatus, open: () -> Unit, showJob: (ShellJob) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(OrionColors.surface1)
        .then(if (status.needsYou) Modifier.border(1.5.dp, OrionColors.needsYou.copy(alpha = .55f), shape) else Modifier)
        .clickable(role = Role.Button, onClick = open)
        .semantics(mergeDescendants = true) { contentDescription = "${project.name}. ${status.text}" }
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(color, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Text(project.name.take(1).uppercase(), style = OrionType.rowTitle.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), color = Color.Black)
            }
            Column(Modifier.weight(1f)) {
                Text(project.name, style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (status.job != null) Text(status.job.title.agentName() + " · " + status.job.age().let { if (it == "now") "just now" else "$it ago" },
                    style = OrionType.secondary.copy(fontSize = 13.sp), maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).background(status.color, CircleShape))
            Text(status.text, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 14.sp), color = OrionColors.label,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val job = status.job
        if (status.needsYou && job != null) PillButton("Answer", { showJob(job) }, style = PillStyle.Primary)
    }
}

@Composable
private fun RoundButton(label: String, onClick: () -> Unit, badge: Int = 0, content: @Composable () -> Unit) {
    Box {
        Box(Modifier.size(42.dp).clip(CircleShape).background(OrionColors.surface1).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) { content() }
        if (badge > 0) Box(Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp).height(19.dp).widthIn(min = 19.dp)
            .background(OrionColors.needsYou, CircleShape).border(2.dp, Color.Black, CircleShape).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center) {
            Text(badge.toString(), style = OrionType.rowTitle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = Color.Black)
        }
    }
}

@Composable
private fun AppIcon(label: String, top: Color, bottom: Color, drawable: Int?, onClick: () -> Unit, modifier: Modifier,
                    vector: ImageVector? = null) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = label }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(58.dp).background(Brush.verticalGradient(listOf(top, bottom)), RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center) {
            if (drawable != null) Icon(painterResource(drawable), null, Modifier.size(30.dp), tint = Color.White)
            else if (vector != null) Icon(vector, null, Modifier.size(28.dp), tint = Color.White)
        }
        Text(label, style = OrionType.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = OrionColors.label, maxLines = 1)
    }
}

@Composable
internal fun AssistantOrb(size: Int) {
    Canvas(Modifier.size(size.dp)) {
        drawCircle(Brush.radialGradient(listOf(Color(0xFF64D2FF), Color(0xFF0A84FF), Color(0xFF5E5CE6), Color(0xFFBF5AF2)),
            center = Offset(this.size.width * .3f, this.size.height * .3f), radius = this.size.width))
    }
}

// ---------------------------------------------------------------------------------------------
// Sheets

/** Pick the agent for a new chat in this project. Signing in happens in Agent setup. */
@Composable
internal fun AgentPickerSheet(projectName: String, current: Agent?, running: Set<Agent>, dismiss: () -> Unit,
                              pick: (Agent) -> Unit, setup: () -> Unit) {
    OrionSheet("New chat", dismiss, subtitle = "in $projectName") {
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

internal fun agentColor(agent: Agent): Color = when (agent) {
    Agent.Claude -> Color(0xFFD97757)
    Agent.Codex -> Color.White
    Agent.Antigravity -> Color(0xFF8AB4F8)
    Agent.Gemini -> Color(0xFFC58AF9)
    Agent.Grok -> Color(0xFFAEAEB2)
}

/** The project's "more" menu: things you need occasionally, kept out of the way. */
@Composable
internal fun ProjectMenuSheet(projectName: String, dismiss: () -> Unit, newChat: () -> Unit, allWindows: () -> Unit, split: (() -> Unit)?,
                              closeTab: (() -> Unit)?, tools: () -> Unit, settings: () -> Unit) {
    OrionSheet(projectName, dismiss) {
        ListCard(color = OrionColors.surface2) {
            OrionRow("New chat with an agent", onClick = newChat)
            OrionRow("All open screens", onClick = allWindows)
            if (split != null) OrionRow("Back to one pane", onClick = split)
            if (closeTab != null) OrionRow("Close this screen", onClick = closeTab)
            OrionRow("More tools", value = "Packages, VM, desktop", onClick = tools)
            OrionRow("Settings", onClick = settings)
        }
        ShellText("Tip: hold a tab to open it beside the current one.", Modifier.padding(horizontal = 4.dp), size = 13, lines = 2)
    }
}
