package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal class ActivitySections(shell: ShellState) {
    val attention = shell.attention
    val running = shell.jobs.filter { it.active }
        .sortedWith(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
    val finished = shell.jobs.filter { it.state == OrionJobState.Finished ||
        (it.seen && (it.state == OrionJobState.Failed || it.state == OrionJobState.Interrupted)) }
        .sortedByDescending { it.updatedAt }

    fun rows(page: ActivityPage) = when (page) {
        ActivityPage.Attention -> attention
        ActivityPage.Running -> running
        ActivityPage.History -> finished
    }
}

@Composable
internal fun ActivityTabs(sections: ActivitySections, tab: Int, change: (Int) -> Unit) {
    SegmentedControl(ActivityPage.entries.map { it.name + " (" + sections.rows(it).size + ")" }, tab, change)
}

// In-memory only. A stream may update the summary, but a new review needs a fresh selection.
@ConsistentCopyVisibility
internal data class ActivityJobTarget private constructor(
    val page: ActivityPage, private val identity: ShellJob, private val owner: ShellWindow?,
    private val roots: Map<String, java.io.File?>,
) {
    companion object {
        fun capture(job: ShellJob, page: ActivityPage, shell: ShellState, projects: List<Project>): ActivityJobTarget {
            val owner = shell.windows.singleOrNull { it.id == job.windowId }
            val roots = listOfNotNull(job.projectId, job.reviewProjectId, owner?.projectId)
                .associateWith { id -> projects.singleOrNull { it.id == id }?.root }
            return ActivityJobTarget(page, job.copy(summary = "", updatedAt = 0),
                owner?.copy(title = "", scroll = 0, pinned = false, jobIds = owner.jobIds.filter { it == job.id },
                    ui = owner.ui.filterKeys { it in setOf("provider", "agentBuild", "customProject") }), roots)
        }
    }

    fun resolve(shell: ShellState, projects: List<Project>, sections: ActivitySections): ShellJob? {
        val current = shell.jobs.singleOrNull { it.id == identity.id } ?: return null
        if (shell.windows.count { it.id == current.windowId } > 1 ||
            shell.windows.any { it.id != current.windowId && current.id in it.jobIds }) return null
        if (current !in sections.rows(page) || capture(current, page, shell, projects) != this) return null
        return current
    }
}

@Composable
internal fun ColumnScope.FocusedActivity(
    target: ActivityJobTarget, shell: ShellState, projects: List<Project>,
    select: (ActivityJobTarget) -> Unit, back: () -> Unit,
) {
    val sections = remember(shell.jobs) { ActivitySections(shell) }
    val current = target.resolve(shell, projects, sections)
    var page by remember(target) { mutableStateOf(target.page) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Activity", Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Back to jobs", back)
    }
    if (current == null) {
        Text("This job changed, moved or ended. Return to jobs and select it again.", style = OrionType.body)
        return
    }
    ActivityTabs(sections, page.tab) { page = ActivityPage.entries[it] }
    key(target, page) {
        val rows = sections.rows(page)
        val focused = page == target.page
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)) {
            if (focused) item {
                ListCard(color = OrionColors.surface2) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val status = if (current.stopRequested && current.active) "Stopping" else current.state.label
                        Text(if (page.name == status) status else page.name + " / " + status,
                            color = OrionColors.accentText, style = OrionType.secondary)
                        Text(current.title, style = OrionType.rowTitle)
                        Text(projects.nameOf(current.reviewProjectId ?: current.projectId) + " / " + current.kind.name,
                            style = OrionType.secondary)
                        Text("Job " + current.id, style = OrionType.secondary)
                        if (current.summary.isNotBlank()) Text(current.summary, style = OrionType.body)
                    }
                }
            }
            if (rows.isEmpty()) item { Text("No jobs here.", style = OrionType.secondary) }
            items(rows.filterNot { focused && it.id == current.id }) { job ->
                CompactJobRow(job, projects, action = "Details") {
                    select(ActivityJobTarget.capture(job, page, shell, projects))
                }
            }
        }
    }
}
