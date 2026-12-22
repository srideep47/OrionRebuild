package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project

private val projectVerb = Regex("""(?:switch to project|switch project|open project)(?: (.+))?""")

/** Empty means browse. Null leaves unrelated requests to the normal command router. */
internal fun projectQuery(input: String): String? {
    val command = input.trim().lowercase().removePrefix("orion, ").removePrefix("please ")
    if (command.trimEnd('.', '!') in setOf("projects", "list projects", "show projects", "my projects", "show my projects")) return ""
    return projectVerb.matchEntire(command)?.groupValues?.get(1)?.trim()
}

/** Bind before opening the picker. Rotation or account changes must never retarget the prompt. */
internal data class ProjectPrompt(
    val provider: String, val label: String, val text: String, val endpoint: DraftEndpoint?,
) {
    fun draft(project: Project) = ProjectDraft(project, provider, label, text, endpoint)
}

/** One picker instance represents one intent. Late IME callbacks cannot switch its purpose. */
internal class ProjectPicker(
    val choices: List<ProjectDestination>,
    filter: String = "",
    val prompt: ProjectPrompt? = null,
) {
    var filter by mutableStateOf(filter)
    val cursor = FieldCursor()
    private var consumed = false

    fun select(choice: ProjectDestination, current: ProjectPicker?, accept: (ProjectDestination) -> Unit) {
        if (current !== this || consumed || choices.none { it === choice }) return
        consumed = true
        accept(choice)
    }
}

internal data class ProjectDestination(val project: Project, val panes: List<ShellWindow>) {
    val window get() = panes.firstOrNull()

    fun matches(query: String) = project.name.equals(query, true) || project.id.equals(query, true)

    fun currentIn(state: ShellState, catalog: List<Project>): Boolean {
        if (catalog.singleOrNull { it.id == project.id } != project) return false
        val now = state.projectDestinations(listOf(project)).single()
        return panes.size == now.panes.size && panes.indices.all { panes[it].sameTarget(now.panes[it]) }
    }
}

/** Never revive a shell, run Git, start an agent or surface another project's split partner. */
internal fun ShellState.projectDestinations(projects: List<Project>): List<ProjectDestination> {
    val opened = windows.filter { it.open }
    val groups = opened.filter { !it.ui["group"].isNullOrBlank() }.groupBy { it.ui["group"] }
    val byProject = opened.groupBy { it.projectId }
    fun passive(w: ShellWindow) = when (w.type) {
        WindowType.Files, WindowType.Editor -> true
        WindowType.Preview -> !w.ui["testedDemoSha256"].isNullOrBlank()
        else -> false
    }
    return projects.distinctBy { it.id }.map { project ->
        val candidates = byProject[project.id].orEmpty()
        val target = candidates.firstOrNull { w ->
            passive(w) && groups[w.ui["group"]].let { group ->
                group == null || group.size == 2 && group.all { it.projectId == project.id && passive(it) }
            }
        }
        val panes = if (target == null) emptyList() else listOf(target) +
            groups[target.ui["group"]].orEmpty().filterNot { it.id == target.id }
        ProjectDestination(project, panes)
    }
}

@Composable
internal fun ColumnScope.ProjectSwitcher(
    request: ProjectPicker, active: String?,
    cancel: () -> Unit, select: (ProjectDestination) -> Unit,
) {
    BackHandler(onBack = cancel)
    val choices = request.choices
    val forDraft = request.prompt != null
    val search = request.filter
    val resumeTyping = remember(request) { request.cursor.range != null }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    fun active() = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    val results = remember(choices, search) {
        val term = search.trim()
        choices.filter { it.project.name.contains(term, true) || it.project.id.contains(term, true) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (forDraft) "Choose project" else "Switch project", Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Cancel", cancel)
    }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        item {
            OrionField(search, { if (active()) request.filter = it }, "Filter by name or ID",
                fill = OrionColors.surface2, cursor = request.cursor, focus = resumeTyping,
                // Folder names and IDs are literal, including when they look like words.
                keyboard = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
                interceptEnterBeforeIme = true, onDone = {
                    if (active() && request.filter == search) results.singleOrNull()?.let(select)
                })
        }
        if (results.isEmpty()) item {
            Text(if (choices.isEmpty()) "No projects available." else "No matching project. Try another name.",
                Modifier.padding(vertical = 14.dp), style = OrionType.secondary)
        }
        items(results, key = { it.project.id }) { choice ->
            val project = choice.project
            val id = if (project.id.startsWith(FOLDER_PREFIX)) project.id.removePrefix(FOLDER_PREFIX)
                else project.id.take(8)
            val location = when {
                choice.window == null -> "Open Files"
                choice.window?.id == active -> "Focused"
                choice.window?.ui?.get("min") == "1" -> "Restore"
                else -> "Focus"
            }
            val detail = choice.panes.joinToString(" + ") { it.title }
            OrionRow(project.name, subtitle = if (forDraft) id else "$id  /  $location $detail".trimEnd(), onClick = { if (active() && request.filter == search) select(choice) })
        }
    }
}
