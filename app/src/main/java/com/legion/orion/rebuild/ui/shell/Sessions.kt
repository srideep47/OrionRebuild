package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * A session is one conversation with an agent in one project. Sessions are Orion's front door: Home and the
 * session menu show the same list, and every tool a project needs opens from inside its session.
 */

@Immutable
internal data class SessionItem(
    val window: ShellWindow,
    val title: String,
    val project: String,
    val state: OrionJobState?,
    val detail: String?,
    val updated: Long,
    val unread: Boolean,
)

@Immutable
internal data class SessionGroup(val title: String, val items: List<SessionItem>)

internal const val SESSION_NAMED = "sessionNamed"

internal val ShellWindow.isSession: Boolean
    get() = type == WindowType.Agent && ui["setup"] != "true" && (projectId != null || open) &&
        (ui["provider"] == "Orion" || Agent.entries.any { it.name == ui["provider"] })

/** A name the user chose, else what they first asked for. */
internal val ShellWindow.sessionTitle: String
    get() {
        val asked = ui["chatPreview"]?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        return when {
            ui[SESSION_NAMED] == "1" -> title
            // Orion's own chats are all called Orion, so they also go by what was asked.
            isAssistantWindow && !title.matches(Regex("Orion( \\d+)?")) -> title
            asked != null -> asked
            isAssistantWindow -> "Orion"
            else -> "New session"
        }
    }

internal fun sessionsOf(shell: ShellState, projects: List<Project>, archived: Boolean = false): List<SessionItem> {
    val jobs = HashMap<String, ShellJob>()
    shell.jobs.forEach { job -> jobs.merge(job.windowId, job) { a, b -> if (b.updatedAt > a.updatedAt) b else a } }
    return shell.windows.filter { it.isSession && (!it.open && it.ui[SESSION_ARCHIVED] == "1") == archived }.map { window ->
        val job = jobs[window.id]
        val state = job?.state?.takeIf {
            it == OrionJobState.NeedsYou || it == OrionJobState.Failed && !job.seen ||
                it == OrionJobState.Running && !job.isOpenEndedSession
        }
        SessionItem(window, window.sessionTitle,
            when (window.projectId) { null -> "No folder yet"; DRIVE_ID -> "Orion drive"; else -> projects.nameOf(window.projectId) },
            state,
            if (state == OrionJobState.NeedsYou) job?.summary?.takeIf { it.isNotBlank() } else null,
            job?.updatedAt ?: 0L,
            unread = job != null && job.state == OrionJobState.Finished && !job.seen)
    }
}

/** Sessions the owner put away. Opening one brings it back. */
@Composable
internal fun ArchivedSheet(sessions: List<SessionItem>, open: (ShellWindow) -> Unit, dismiss: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    OrionSheet("Archived sessions", dismiss, subtitle = "Open one to bring it back to the list.") {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            items(sessions, key = { it.window.id }) { item ->
                OrionRow(item.title, subtitle = listOfNotNull(item.project, sessionAge(item.updated, now)).joinToString(" · "),
                    onClick = { open(item.window) })
            }
        }
    }
}

/** What needs the user comes first, then what is running, then the rest by day. */
internal fun groupSessions(items: List<SessionItem>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<SessionGroup> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun day(item: SessionItem): LocalDate? = item.updated.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    val titles = listOf("Needs you", "Working", "Pinned", "Today", "Yesterday", "This week", "Earlier")
    return items.groupBy { item ->
        val on = day(item)
        when {
            item.state == OrionJobState.NeedsYou -> 0
            item.state == OrionJobState.Running -> 1
            item.window.pinned -> 2
            on == null -> 6
            !on.isBefore(today) -> 3
            on == today.minusDays(1) -> 4
            on.isAfter(today.minusDays(7)) -> 5
            else -> 6
        }
    }.toSortedMap().map { (at, rows) -> SessionGroup(titles[at], rows.sortedByDescending { it.updated }) }
}

internal fun sessionAge(updated: Long, now: Long): String? {
    if (updated <= 0) return null
    val minutes = ((now - updated) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 24 * 60 -> "${minutes / 60}h"
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)}d"
        else -> "${minutes / (7 * 24 * 60)}w"
    }
}

@Stable
internal class SessionActions(
    val open: (ShellWindow) -> Unit,
    val pin: (ShellWindow) -> Unit,
    val rename: (ShellWindow) -> Unit,
    val archive: (ShellWindow) -> Unit,
)

internal fun LazyListScope.sessionList(groups: List<SessionGroup>, now: Long, current: String?, actions: SessionActions) {
    groups.forEach { group ->
        item("group:" + group.title, contentType = "heading") {
            Text(group.title, Modifier.animateItem(OrionMotion.enter(160), OrionMotion.glide(), OrionMotion.exit(110))
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
                style = OrionType.secondary.copy(fontSize = 13.5.sp),
                color = if (group.title == "Needs you") OrionColors.needsYouText else OrionColors.secondaryLabel)
        }
        items(group.items, key = { it.window.id }, contentType = { "session" }) { item ->
            SessionRow(item, now, item.window.id == current, actions,
                Modifier.animateItem(OrionMotion.enter(160), OrionMotion.glide(), OrionMotion.exit(110)))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(item: SessionItem, now: Long, current: Boolean, actions: SessionActions, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().clip(OrionShapes.card).background(if (current) OrionColors.surface2 else Color.Transparent)
            .combinedClickable(role = Role.Button, onLongClickLabel = "Session options", onLongClick = { menu = true }) { actions.open(item.window) }
            .heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = OrionType.body.copy(fontSize = 16.sp, lineHeight = 21.sp,
                    fontWeight = if (item.unread || item.state == OrionJobState.NeedsYou) FontWeight.SemiBold else FontWeight.Medium),
                    color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.detail ?: listOfNotNull(item.project, sessionAge(item.updated, now)).joinToString(" · "),
                    style = OrionType.secondary.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = if (item.state == OrionJobState.Failed) OrionColors.failedText else OrionColors.secondaryLabel,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when {
                item.state != null -> StatusGlyph(item.state, size = 17.dp)
                item.unread -> Box(Modifier.padding(horizontal = 4.dp).size(9.dp).background(OrionColors.accent, CircleShape)
                    .semantics { contentDescription = "New reply" })
            }
        }
        if (menu) OrionContextMenu(buildList {
            add(OrionMenuAction(if (item.window.pinned) "Unpin" else "Pin", { actions.pin(item.window) }, OrionIcons.Pin))
            add(OrionMenuAction("Rename", { actions.rename(item.window) }, OrionIcons.Rename))
            add(OrionMenuAction("Archive", { actions.archive(item.window) }, OrionIcons.Archive,
                subtitle = if (item.state == OrionJobState.Running) "Its work keeps running" else null))
        }, { menu = false })
    }
}

internal fun agentShort(provider: String?): String? = when (provider) {
    null -> null
    "Orion" -> "Orion"
    else -> Agent.entries.firstOrNull { it.name == provider }?.let { if (it == Agent.Claude) "Claude" else it.label.removeSuffix(" CLI").removeSuffix(" Build") }
}
