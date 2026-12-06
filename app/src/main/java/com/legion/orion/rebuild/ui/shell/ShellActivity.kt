package com.legion.orion.rebuild.ui.shell

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActivitySheet(shell: ShellState, projects: List<Project>, initial: Int, dismiss: () -> Unit,
                          show: (ShellJob) -> Unit, openBesideAgent: (ShellJob) -> Unit,
                          respond: (ShellJob, String) -> Unit, onReturn: () -> Unit,
                          restart: (ShellJob) -> Unit, dismissAllInterrupted: (() -> Unit)? = null) {
    var tab by rememberSaveable { mutableIntStateOf(initial) }
    var replying by rememberSaveable { mutableStateOf<String?>(null) }
    var answer by rememberSaveable { mutableStateOf("") }
    var expandedIds by remember { mutableStateOf(emptySet<String>()) }
    var showRecentFinished by rememberSaveable { mutableStateOf(false) }

    val running = remember(shell.jobs) {
        shell.jobs.filter { it.active }.sortedWith(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
    }
    val finished = remember(shell.jobs) {
        shell.jobs.filter { it.state == OrionJobState.Finished || (it.state == OrionJobState.Failed && it.seen) }
            .sortedByDescending { it.updatedAt }
    }
    val attention = shell.attention
    val recent = shell.unseenFinished
    val maxHeight = (LocalConfiguration.current.screenHeightDp * .78f).dp
    val count = shell.openWindows.size
    OrionSheet("Activity", dismiss, Modifier.height(maxHeight), subtitle = "${running.size} active · $count ${if (count == 1) "window" else "windows"}", headerGap = 5.dp) {
        // Vital status strip at a glance
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VitalSummaryChip("Needs you", attention.size, if (attention.isNotEmpty()) OrionColors.needsYou else OrionColors.secondaryLabel, Modifier.weight(1f)) { tab = 0 }
            VitalSummaryChip("Running", running.size, if (running.isNotEmpty()) OrionColors.accent else OrionColors.secondaryLabel, Modifier.weight(1f)) { tab = 1 }
            VitalSummaryChip("Done", finished.size, OrionColors.secondaryLabel, Modifier.weight(1f)) { tab = 2 }
        }
        Spacer(Modifier.height(6.dp))
        SegmentedControl(listOf("Attention (${attention.size})", "Running (${running.size})", "History (${finished.size})"),
            tab, { tab = it })
        Spacer(Modifier.height(7.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab != 0) {
                val rows = if (tab == 1) running else finished
                if (rows.isEmpty()) item {
                    ListCard(color = OrionColors.surface2) { OrionRow(if (tab == 1) "No running tasks" else "No finished tasks") }
                }
                items(rows, key = { it.id }) { job -> CompactJobRow(job, projects) { show(job) } }
                return@LazyColumn
            }
            if (attention.isEmpty()) item {
                ListCard(color = OrionColors.surface2) { OrionRow("All clear — nothing needs your input") }
            }
            // Replacing a request must cancel taps and drafts that belonged to the previous one.
            items(attention, key = { it.requestId ?: it.id }) { job ->
                val expanded = job.id in expandedIds
                val shape = RoundedCornerShape(16.dp)
                Column(Modifier.fillMaxWidth().background(OrionColors.surface2, shape)
                    .then(if (job.state == OrionJobState.Failed) Modifier.border(1.5.dp, OrionColors.failed.copy(alpha = .55f), shape) else Modifier)
                    .padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Vital row first: status + title + project/age + expand toggle
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusGlyph(job.state, size = 18.dp)
                        Column(Modifier.weight(1f)) {
                            ShellText(job.title, size = 15, bold = true, color = OrionColors.label)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ProjectMark(projects, job.projectId, TileSize.Mini)
                                ShellText(projects.nameOf(job.projectId) + " · " + job.state.label + " · " + job.age())
                            }
                        }
                        if (job.summary.isNotBlank() || job.state == OrionJobState.Failed) {
                            Text(
                                if (expanded) "Hide ▴" else "Details ▾",
                                style = OrionType.secondary.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                color = OrionColors.accentText,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    expandedIds = if (expanded) expandedIds - job.id else expandedIds + job.id
                                }.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    // Primary 1-tap actions only
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (job.state == OrionJobState.NeedsYou && job.input == JobInput.Approval) {
                            PillButton("Allow once", { respond(job, "allow") }, style = PillStyle.Primary)
                            PillButton("Deny", { respond(job, "deny") })
                        } else if (job.state == OrionJobState.NeedsYou && job.input == JobInput.Reply) {
                            PillButton("Reply…", { replying = job.requestId; answer = "" }, style = PillStyle.Primary)
                        } else if (job.state == OrionJobState.Failed && job.restartable) {
                            PillButton(if (job.kind == JobKind.Build) "Re-run" else "Restart", { restart(job) },
                                enabled = running.none { it.windowId == job.windowId }, style = PillStyle.Primary)
                        }
                        PillButton("Open", { show(job) }, style = PillStyle.Neutral)
                    }

                    // Secondary details & logs collapsed by default
                    if (expanded) {
                        if (job.summary.isNotBlank()) {
                            Text(
                                job.summary,
                                Modifier.fillMaxWidth().background(OrionColors.surface1, RoundedCornerShape(10.dp)).padding(9.dp),
                                style = OrionType.code.copy(color = if (job.state == OrionJobState.Failed) OrionColors.failedText else OrionColors.label),
                                maxLines = 6,
                            )
                        }
                        if (job.state == OrionJobState.Failed && job.kind == JobKind.Build) {
                            PillButton("Open log beside Agent", { openBesideAgent(job) }, style = PillStyle.Tinted)
                        }
                    }

                    if (replying != null && replying == job.requestId) {
                        OrionField(answer, { answer = it }, "Reply", focus = true, fill = OrionColors.surface1,
                            keyboard = androidx.compose.foundation.text.KeyboardOptions(
                                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences))
                        PillButton("Send reply", { respond(job, answer); replying = null }, enabled = answer.isNotBlank(), style = PillStyle.Primary)
                    }
                }
            }
            if (recent.isNotEmpty()) {
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { showRecentFinished = !showRecentFinished }.padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader("Finished recently (${recent.size})")
                        Text(if (showRecentFinished) "Hide ▴" else "Show ▾", style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.accentText)
                    }
                }
                if (showRecentFinished) {
                    items(recent, key = { "recent-" + it.id }) { job -> CompactJobRow(job, projects) { show(job) } }
                }
            }
        }
        shell.returnPoint?.let { point ->
            shell.windows.firstOrNull { it.id == point.windowId }?.let { w ->
                PillButton("↩ Return to ${w.displayTitle}", onReturn, style = PillStyle.Tinted)
            }
        }
        val unseenInterrupted = shell.jobs.count { it.state == OrionJobState.Interrupted && !it.seen }
        if (unseenInterrupted > 0 && dismissAllInterrupted != null) {
            PillButton("Dismiss $unseenInterrupted interrupted", dismissAllInterrupted, style = PillStyle.Plain)
        }
    }
}

@Composable
private fun VitalSummaryChip(label: String, count: Int, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text("$count", style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = accent)
        Text(label, style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.secondaryLabel, maxLines = 1)
    }
}

/** One-line job row used for running and finished work, matching the design's compact "Finished" row. */
@Composable
internal fun CompactJobRow(job: ShellJob, projects: List<Project>, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(OrionColors.surface2, RoundedCornerShape(16.dp))
        .clickable(onClick = open).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusGlyph(job.state, size = 18.dp)
        Column(Modifier.weight(1f)) {
            ShellText(job.title, size = 15, bold = true, color = OrionColors.label)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProjectMark(projects, job.projectId, TileSize.Mini)
                ShellText(listOf(projects.nameOf(job.projectId), job.summary.ifBlank { job.state.label }, job.age())
                    .joinToString(" · "))
            }
        }
        ShellText("Open", color = OrionColors.accentText, size = 15, bold = true)
    }
}

@Composable
internal fun ShellRecovery(shell: ShellState, projects: List<Project>, dismiss: () -> Unit,
                           restart: (ShellJob) -> Unit, openLast: (ShellWindow) -> Unit,
                           dismissAll: (() -> Unit)? = null) {
    val context = LocalContext.current
    val lost = shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen }.sortedByDescending { it.updatedAt }
    val safeGroup = lost.filter { it.kind == JobKind.Agent || it.kind == JobKind.Server }
    val last = shell.openWindows.firstOrNull()
    var confirm by remember { mutableStateOf<ShellJob?>(null) }
    Column(Modifier.fillMaxSize().background(OrionColors.bg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(56.dp).background(OrionColors.surface2, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        Icon(OrionIcons.Recover, null, Modifier.size(28.dp), tint = OrionColors.label)
                    }
                    Text("Welcome back", style = OrionType.sheetTitle.copy(fontSize = 24.sp))
                    val windows = shell.openWindows.size
                    val restored = if (windows == 1) "1 window restored." else "$windows windows restored."
                    val interrupted = if (lost.size == 1) "1 job was interrupted" else "${lost.size} jobs were interrupted"
                    ShellText("$restored $interrupted when Orion stopped.",
                        lines = 3, size = 14)
                }
            }
            item { SectionHeader("Interrupted · ${lost.size}") }
            items(lost, key = { it.id }) { job ->
                ListCard {
                    OrionRow(job.title, leading = { StatusGlyph(job.state, size = 18.dp) },
                        trailing = { PillButton(if (job.kind == JobKind.Build) "Re-run" else "Restart", {
                            if (job.kind == JobKind.Build) confirm = job else restart(job)
                        }) })
                    ShellText(projects.nameOf(job.projectId) + " · " + job.summary.ifBlank { "Interrupted" },
                        Modifier.padding(start = 42.dp, end = 12.dp, bottom = 10.dp), size = 12, lines = 2)
                }
            }
            if (last != null) item {
                SectionHeader("You were in")
                Spacer(Modifier.height(8.dp))
                ListCard {
                    OrionRow(last.displayTitle, leading = { ProjectMark(projects, last.projectId) }, value = "Go back", onClick = { openLast(last) })
                }
            }
            item {
                Column(Modifier.fillMaxWidth().background(OrionColors.needsYou.copy(alpha = .14f), RoundedCornerShape(16.dp))
                    .padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShellText("Fewer interruptions on this phone", color = OrionColors.needsYouText, size = 14, bold = true)
                    ShellText("While jobs run, Orion keeps a notification visible. Android’s battery settings control background restrictions for this app.",
                        color = OrionColors.label, lines = 4)
                    ShellAction("Open battery settings") {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Go to Desktop", dismiss)
            if (dismissAll != null && lost.isNotEmpty()) PillButton("Dismiss all", dismissAll)
            if (safeGroup.isNotEmpty()) PillButton("Restart all ${safeGroup.size}", { safeGroup.forEach(restart) }, style = PillStyle.Primary)
        }
    }
    confirm?.let { job ->
        Confirmation("Re-run ${job.title}?", "This starts the build again.", "Re-run", { confirm = null }) {
            confirm = null
            restart(job)
        }
    }
}

@Composable
internal fun Confirmation(title: String, message: String, action: String, dismiss: () -> Unit,
                          cancel: String = "Cancel", onCancel: () -> Unit = dismiss, confirm: () -> Unit) {
    OrionSheet(title, dismiss) {
        ShellText(message, lines = 4, size = 14)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            PillButton(cancel, onCancel)
            PillButton(action, confirm, style = PillStyle.Destructive)
        }
    }
}
