package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellJob
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal enum class ActivityPage(val overlay: String, val tab: Int) {
    Attention("activity", 0), Running("activity-running", 1), History("activity-history", 2)
}

internal enum class WorkspaceJobFilter(val title: String, val empty: String) {
    Interrupted("Interrupted jobs", "No interrupted jobs are waiting for review in any workspace."),
    Running("Running jobs", "No jobs are running or waiting for input in any workspace."),
    Failed("Failed jobs", "No failed jobs in Activity.");

    fun rows(shell: ShellState) = shell.jobs.filter {
        when (this) {
            Interrupted -> it.state == OrionJobState.Interrupted && !it.seen
            Running -> it.active
            Failed -> it.state == OrionJobState.Failed
        }
    }.sortedByDescending { it.updatedAt }

    fun page(rows: List<ShellJob>) = when (this) {
        Running -> ActivityPage.Running
        Failed -> if (rows.any { !it.seen }) ActivityPage.Attention else ActivityPage.History
        Interrupted -> ActivityPage.Attention
    }

    fun hint(rows: List<ShellJob>): String = if (rows.isEmpty()) empty else when (this) {
        Interrupted -> "All workspaces. Open Activity to review recovery options."
        Running -> "All workspaces, including jobs waiting for input."
        Failed -> "New failures appear in Attention. Reviewed failures are in History."
    }

    fun status(job: ShellJob): String = when (this) {
        Running -> when {
            job.stopRequested -> "Stopping"
            job.state == OrionJobState.NeedsYou -> "Waiting for input"
            else -> "Running"
        }
        Failed -> if (job.seen) "Reviewed" else "Needs review"
        Interrupted -> "Interrupted"
    }
}

internal fun ShellState.pendingInterruptions() = WorkspaceJobFilter.Interrupted.rows(this)

private val jobSpaces = Regex("\\s+")

/** Scope searches to visible metadata. Never inspect summaries, details or transcripts. */
internal fun List<ShellJob>.matchingJobs(query: String, names: Map<String, String>): List<ShellJob> {
    if (query.isBlank()) return this
    val terms = query.trim().split(jobSpaces)
    return filter { job ->
        val project = job.projectId?.let(names::get).orEmpty()
        terms.all { term ->
            job.title.contains(term, ignoreCase = true) || project.contains(term, ignoreCase = true) ||
                job.kind.name.contains(term, ignoreCase = true) ||
                (term.length >= minOf(8, job.id.length) && job.id.startsWith(term, ignoreCase = true))
        }
    }
}

/** Only fixed phrases and aggregate counts may go to the offline voice. */
internal fun WorkspaceJobFilter.spokenCounts(matches: List<ShellJob>, total: Int): String {
    if (total == 0) return empty
    val count = matches.size
    if (count == 0) return "$title. No matches out of $total."
    val prefix = if (count == total) "$title. $total total." else "$title. $count of $total match."
    return when (this) {
        WorkspaceJobFilter.Running -> {
            val stopping = matches.count { it.stopRequested }
            val waiting = matches.count { !it.stopRequested && it.state == OrionJobState.NeedsYou }
            val running = count - stopping - waiting
            "$prefix $running running, $waiting waiting for input." + if (stopping > 0) " $stopping stopping." else ""
        }
        WorkspaceJobFilter.Failed -> {
            val reviewed = matches.count { it.seen }
            val fresh = count - reviewed
            "$prefix $fresh new, $reviewed reviewed."
        }
        WorkspaceJobFilter.Interrupted -> "$prefix Awaiting review."
    }
}

/** A read-only slice of Activity. Recovery actions stay behind a separate tap. */
@Composable
internal fun ColumnScope.WorkspaceJobs(
    filter: WorkspaceJobFilter,
    shell: ShellState, projects: List<Project>, back: () -> Unit, activity: (ActivityPage) -> Unit,
    initialQuery: String = "", temporary: Boolean = false, reader: ResultSpeech? = null,
) {
    var query by if (temporary) remember(filter) { mutableStateOf(initialQuery) }
        else rememberSaveable(filter) { mutableStateOf(initialQuery) }
    val focus = LocalFocusManager.current
    var target by remember(filter) { mutableStateOf<ActivityJobTarget?>(null) }
    BackHandler {
        when {
            target != null -> target = null
            query.isNotEmpty() -> query = ""
            else -> back()
        }
    }
    val rows = remember(filter, shell.jobs) { filter.rows(shell) }
    val names = remember(projects) { projects.associate { it.id to it.name } }
    val ids = remember(rows) { rows.displayIds { it.id } }
    val matches = remember(rows, names, query) { rows.matchingJobs(query, names) }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    target?.let {
        FocusedActivity(it, shell, projects, { target = it }, { target = null })
        return
    }
    val speech = rememberResultSpeech(reader)
    val spoken = remember(filter, matches, rows.size) { filter.spokenCounts(matches, rows.size) }
    DisposableEffect(speech, query, spoken) { onDispose { speech.stop() } }
    val count = if (query.isBlank()) rows.size.toString() else matches.size.toString() + " of " + rows.size
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(filter.title + " (" + count + ")", Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Back", back)
    }
    HistorySearch(query, "Project, title, kind or ID", "Search jobs") { query = it }
    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)) {
        if (query.isBlank() || matches.isEmpty()) item {
            val text = if (rows.isNotEmpty() && matches.isEmpty()) "No matching jobs. Try another project, title, kind or ID."
                else filter.hint(rows)
            Text(text, style = OrionType.secondary)
        }
        items(matches, key = { it.id }) { job ->
            ListCard(color = OrionColors.surface2) {
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show in Activity") {
                    focus.clearFocus()
                    target = ActivityJobTarget.capture(job, filter.page(listOf(job)), shell, projects)
                }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(job.title, style = OrionType.rowTitle)
                    if (filter != WorkspaceJobFilter.Interrupted) Text(filter.status(job), style = OrionType.secondary)
                    val name = job.projectId?.let { names[it] ?: "Workspace unavailable" } ?: "No project"
                    Text(listOf(name, job.kind.name, ids.getValue(job.id), job.age()).joinToString(" · "), style = OrionType.secondary)
                    if (job.summary.isNotBlank()) Text(job.summary, style = OrionType.body, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text("Show in Activity", style = OrionType.secondary, color = OrionColors.accentText)
                }
            }
        }
    }
    speech.error?.let { Text(it, style = OrionType.secondary, color = OrionColors.failedText) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PillButton("Open Activity", {
            speech.stop()
            activity(filter.page(matches.ifEmpty { rows }))
        }, Modifier.weight(1f), style = PillStyle.Primary)
        if (speech.active) PillButton("Stop reading", { speech.stop() }, Modifier.weight(1f), style = PillStyle.Tinted)
        else PillButton("Read counts", { speech.read(spoken) }, Modifier.weight(1f))
    }
}
