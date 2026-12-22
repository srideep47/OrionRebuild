package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.legion.orion.rebuild.workspace.Project
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import java.text.DateFormat
import java.util.Date

internal data class TaskEntry(val window: ShellWindow, val job: ShellJob?, val time: Long)

internal fun ShellState.taskTimeline(): List<List<TaskEntry>> {
    val byWindow = jobs.groupBy { it.windowId }
    return windows.asSequence().filter { w ->
        (w.isAssistantWindow || byWindow[w.id]?.any { it.reviewPending } == true) &&
            (w.open || w.archivedAt != null || w.jobIds.isNotEmpty()) &&
            (w.ui["provider"] == "Orion" || Agent.entries.any { it.name == w.ui["provider"] })
    }.map { w ->
        val events = byWindow[w.id].orEmpty()
        val job = events.filter { it.active }.minWithOrNull(
            compareBy<ShellJob> { it.priority }.thenByDescending { it.reviewPending }.thenByDescending { it.updatedAt })
            ?: events.maxByOrNull { it.updatedAt }
        TaskEntry(w, job, maxOf(w.ui[ASSISTANT_CREATED]?.toLongOrNull() ?: 0L,
            w.archivedAt ?: 0L, job?.updatedAt ?: 0L))
    }.groupBy { it.window.assistantTaskId }.values.map { it.sortedByDescending(TaskEntry::time) }
        .sortedByDescending { it.first().time }
}

private val taskSpaces = Regex("\\s+")

internal enum class TaskRoute(val initialStatus: OrionJobState?, val jobs: WorkspaceJobFilter? = null) {
    Recent(null), Pending(OrionJobState.NeedsYou), Running(OrionJobState.Running),
    Interrupted(OrionJobState.Interrupted), Failed(OrionJobState.Failed), Finished(OrionJobState.Finished),
    InterruptedJobs(null, WorkspaceJobFilter.Interrupted),
    RunningJobs(null, WorkspaceJobFilter.Running),
    FailedJobs(null, WorkspaceJobFilter.Failed)
}

internal data class TaskLookup(val route: TaskRoute, val query: String, val requireQuery: Boolean = true) {
    val valid get() = if (!requireQuery) route.jobs != null && query.isEmpty() else query.isNotBlank() && query.length <= 128 && '\n' !in query && '\r' !in query
}

// Reserve only explicit search forms. "Find tasks in the build script" stays a development request.
private val lookupCommand = Regex(
    """(?:orion,\s+)?(?:please\s+)?find\s+((?:(?:recent|running|failed|interrupted|finished|completed)\s+)?tasks|(?:running|failed|interrupted)\s+jobs|pending reviews)(?:\s*:\s*|\s+matching(?:\s+|$))([\s\S]*)""",
    RegexOption.IGNORE_CASE
)

internal fun taskLookup(input: String): TaskLookup? {
    taskRoute(input)?.takeIf { it.jobs != null }?.let { return TaskLookup(it, "", requireQuery = false) }
    val match = lookupCommand.matchEntire(input.trim()) ?: return null
    val scope = match.groupValues[1]
    val route = if (scope.equals("tasks", true)) TaskRoute.Recent else taskRoute("show $scope") ?: return null
    return TaskLookup(route, match.groupValues[2].trim().trimEnd('.', '!', '?'))
}

private fun taskCommand(input: String) = input.trim().lowercase().trimEnd('.', '!', '?').replace(taskSpaces, " ")
        .removePrefix("orion, ").removePrefix("please ")

/** Require an edit for clipped local verbs. Never guess an action or forward the fragment. */
internal fun clippedTaskCommand(input: String): Boolean {
    val command = taskCommand(input)
    val verb = command.substringBefore(' ')
    val full = when (verb) {
        "how", "ow", "w" -> "show"
        "pen", "en", "n" -> "open"
        "ind", "nd", "d" -> return taskLookup("find" + command.removePrefix(verb)) != null
        else -> return false
    }
    return taskRoute(full + command.removePrefix(verb)) != null
}

internal fun taskRoute(input: String): TaskRoute? {
    return when (taskCommand(input)) {
        "recent tasks", "show recent tasks", "open recent tasks" -> TaskRoute.Recent
        "running jobs", "show running jobs", "open running jobs" -> TaskRoute.RunningJobs
        "failed jobs", "show failed jobs", "open failed jobs" -> TaskRoute.FailedJobs
        "running tasks", "show running tasks", "open running tasks" -> TaskRoute.Running
        "interrupted jobs", "show interrupted jobs", "open interrupted jobs" -> TaskRoute.InterruptedJobs
        "interrupted tasks", "show interrupted tasks", "open interrupted tasks" -> TaskRoute.Interrupted
        "failed tasks", "show failed tasks", "open failed tasks" -> TaskRoute.Failed
        "finished tasks", "show finished tasks", "open finished tasks", "show completed tasks" -> TaskRoute.Finished
        "pending reviews", "show pending reviews", "open pending reviews", "show pending approvals",
        "what needs me", "what needs my attention", "what needs my approval",
        "show tasks that need me", "show needs you" -> TaskRoute.Pending
        else -> null
    }
}

private val TaskEntry.displayTitle: String
    get() {
        val provider = window.chatProviderLabel
        return if (window.title.startsWith(provider)) window.title else provider + " \u00b7 " + window.title
    }

internal class TaskFilter(query: String, private val state: OrionJobState?) {
    private val terms = if (query.isBlank()) emptyList() else query.trim().split(taskSpaces)
    val empty get() = state == null && terms.isEmpty()

    fun accepts(entry: TaskEntry, names: Map<String, String>): Boolean {
        if (state != null && entry.job?.state != state) return false
        if (terms.isEmpty()) return true
        return entry.window.matchesChat(terms, names)
    }
}

/** Require a single matching chat, then keep its linked context intact and in time order. */
internal fun List<List<TaskEntry>>.matchingTasks(
    filter: TaskFilter,
    names: Map<String, String>,
): List<List<TaskEntry>> = if (filter.empty) this else filter { group -> group.any { filter.accepts(it, names) } }

private val filters = TaskRoute.entries.mapNotNull { it.initialStatus }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StatusButton(label: String, active: Boolean, choose: () -> Unit) {
    val anchor = remember { BringIntoViewRequester() }
    if (active) LaunchedEffect(anchor) { anchor.bringIntoView() }
    PillButton(label, choose, modifier = Modifier.bringIntoViewRequester(anchor).semantics { selected = active },
        style = if (active) PillStyle.Primary else PillStyle.Neutral)
}

@Composable
internal fun ColumnScope.AssistantTimeline(
    shell: ShellState,
    projects: List<Project>,
    back: () -> Unit,
    review: (ShellJob) -> ReviewFailure?,
    route: TaskRoute,
    initialQuery: String = "",
    temporary: Boolean = false,
    select: (ShellWindow) -> Unit,
) {
    val groups = remember(shell.windows, shell.jobs) { shell.taskTimeline() }
    val ids = remember(groups) { groups.flatten().map { it.window }.chatIds() }
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val names = remember(projects) { projects.associate { it.id to it.name } }
    var query by if (temporary) remember { mutableStateOf(initialQuery) }
        else rememberSaveable { mutableStateOf(initialQuery) }
    var status by rememberSaveable(route) { mutableStateOf(route.initialStatus) }
    val filter = remember(query, status) { TaskFilter(query, status) }
    val matches = remember(groups, names, filter) { groups.matchingTasks(filter, names) }
    BackHandler {
        when {
            query.isNotEmpty() -> query = ""
            status != null -> status = null
            else -> back()
        }
    }
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 420
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (compact) {
            Box(Modifier.weight(1f)) {
                HistorySearch(query, "Search recent tasks", "Search recent tasks") { query = it }
            }
        } else Text("Recent tasks", Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Back", back)
    }
    if (!compact) HistorySearch(query, "Agent, title, workspace or ID", "Search recent tasks") { query = it }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusButton("All", status == null) { status = null }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            filters.forEach { choice ->
                StatusButton(choice.label, status == choice) { status = choice }
            }
        }
    }
    var reviewFailure by remember(query, status) { mutableStateOf<ReviewFailure?>(null) }
    ReviewFeedback(reviewFailure)
    val rows = remember(groups) { groups.sumOf { it.size }.coerceIn(2, 8) }
    Box(Modifier.weight(1f, fill = false).fillMaxWidth().height((rows * 64).dp)) {
        if (matches.isEmpty()) {
            val selected = status
            Text(when {
                status == OrionJobState.NeedsYou && query.isBlank() -> "No assistant tasks need your attention. Choose All to see recent tasks."
                selected != null && query.isBlank() -> "No " + selected.label.lowercase() + " assistant tasks. Choose All to see recent tasks."
                groups.isEmpty() -> "No assistant tasks yet."
                else -> "No matches. Change the search or task status."
            },
                style = OrionType.secondary)
            return@Box
        }
        val scroll = key(query, status) { rememberLazyListState() }
        LazyColumn(state = scroll, modifier = Modifier.fillMaxWidth()) {
            if (!compact) item(key = "summary") {
                val count = matches.size.toString() + if (matches.size == 1) " task" else " tasks"
                val chats = matches.sumOf { it.size }
                val total = if (chats == matches.size) count else count + " \u00b7 " + chats + " chats"
                Text(total + ". Select to review without running.",
                    Modifier.padding(bottom = 6.dp), style = OrionType.secondary)
            }
            matches.forEach { group ->
                itemsIndexed(group, key = { _, entry -> "chat-" + entry.window.id }) { index, entry ->
                    val window = entry.window
                    val top = if (index == 0) 16.dp else 0.dp
                    val last = index == group.lastIndex
                    val bottom = if (last) 16.dp else 0.dp
                    val stamp = entry.time.takeIf { it > 0 }?.let { date.format(Date(it)) }
                    val linked = if (filter.accepts(entry, names)) null else "Linked"
                    val details = listOfNotNull(linked, ids[window.id], names[window.assistantProjectId], window.conversationLocation, stamp)
                    Box(Modifier.padding(bottom = if (last) 8.dp else 0.dp)
                        .clip(RoundedCornerShape(top, top, bottom, bottom)).background(OrionColors.surface2)) {
                        OrionRow(entry.displayTitle, subtitle = details.joinToString(" \u00b7 "),
                            value = when {
                                entry.job?.reviewPending != true -> entry.job?.state?.label
                                entry.job.input == JobInput.AgentReview -> "Review in chat"
                                else -> "Review"
                            },
                            divider = !last, onClick = {
                                if (entry.job?.reviewPending == true) reviewFailure = review(entry.job) else select(window)
                            })
                    }
                }
            }
        }
    }
}
