package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.archivedAt
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

internal val ShellWindow.assistantProjectId: String?
    get() = if (ui["provider"] == "Orion") ui["customProject"]?.ifBlank { null } else projectId

internal val ShellWindow.conversationLocation: String
    get() = when {
        open && ui["min"] == "1" -> "Minimized"
        open -> "Open"
        archivedAt != null -> "Archived"
        else -> "Closed"
    }

private val whitespace = Regex("\\s+")

internal val ShellWindow.chatProviderLabel: String
    get() = Agent.entries.firstOrNull { it.name == ui["provider"] }?.label ?: "Orion Agent"

// Keep IDs stable while filtering. Expand collisions in the original scope.
internal fun List<ShellWindow>.chatIds(): Map<String, String> = displayIds { it.id }

internal inline fun <T> List<T>.displayIds(crossinline id: (T) -> String): Map<String, String> {
    val counts = groupingBy { id(it).take(8).lowercase() }.eachCount()
    return associate { item ->
        val full = id(item)
        val short = full.take(8)
        full to if (counts[short.lowercase()] == 1) short else full
    }
}

internal fun ShellWindow.matchesChat(terms: List<String>, projects: Map<String, String>): Boolean {
    val workspace = projects[assistantProjectId].orEmpty()
    val provider = chatProviderLabel
    return terms.all { term ->
        title.contains(term, ignoreCase = true) || workspace.contains(term, ignoreCase = true) ||
            provider.contains(term, ignoreCase = true) ||
            (term.length >= 8 && id.startsWith(term, ignoreCase = true))
    }
}

// Filter inside the caller's provider or task without reading drafts or transcripts.
internal fun List<ShellWindow>.matchingChats(query: String, projects: Map<String, String>): List<ShellWindow> {
    if (query.isBlank()) return this
    val terms = query.trim().split(whitespace)
    return filter { it.matchesChat(terms, projects) }
}

@Composable
internal fun HistorySearch(query: String, hint: String, label: String, update: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OrionField(query, { update(it.take(128)) }, hint,
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        keyboard = KeyboardOptions(imeAction = ImeAction.Done),
        leading = { Icon(OrionIcons.Search, null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel) },
        onDone = { focus.clearFocus() })
}

@Composable
internal fun ColumnScope.ConversationPicker(
    title: String,
    choices: List<ShellWindow>,
    projects: List<Project>,
    shell: ShellState,
    selected: String?,
    linked: Boolean,
    back: () -> Unit,
    select: (ShellWindow) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val names = remember(projects) { projects.associate { it.id to it.name } }
    val ids = remember(choices) { choices.chatIds() }
    val matches = remember(query, choices, names) { choices.matchingChats(query, names) }
    BackHandler { if (query.isNotEmpty()) query = "" else back() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = OrionType.sheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        PillButton("Back", back)
    }
    HistorySearch(query, "Agent, title, workspace or ID", "Search conversations") { query = it }
    Text(when {
        choices.isEmpty() -> "No conversations available."
        matches.isEmpty() -> "No matches. Try another name or window ID."
        query.isBlank() -> "Choose a chat to resume. Nothing is sent."
        else -> matches.size.toString() + " of " + choices.size + " conversations"
    }, Modifier.padding(vertical = 8.dp), style = OrionType.secondary)
    // Reserve space from the unfiltered list so typing never moves the search field.
    // ColumnScope limits this to the remaining space above the keyboard.
    Box(Modifier.weight(1f, fill = false).fillMaxWidth().height((choices.size.coerceAtMost(8) * 56).dp)) {
        if (matches.isEmpty()) return@Box
        val list = key(query) { androidx.compose.foundation.lazy.rememberLazyListState() }
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
            itemsIndexed(matches, key = { _, item -> item.id }) { index, item ->
                val ownerLabel = if (linked) item.chatProviderLabel else null
                val details = listOfNotNull(ids[item.id], ownerLabel, names[item.assistantProjectId],
                    shell.jobFor(item)?.state?.label, item.conversationLocation)
                OrionRow(item.title, subtitle = details.joinToString(" \u00b7 "),
                    value = if (item.id == selected) "Selected" else null,
                    divider = index < matches.lastIndex, onClick = { select(item) })
            }
        }
    }
}
