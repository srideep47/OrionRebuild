package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project
import java.io.File

/** One project and everything open in it. The drive is the space for windows without a project. */
@Immutable
internal data class Space(
    val id: String,
    val name: String,
    val path: String,
    val root: File?,
    val color: Color,
    val windows: List<ShellWindow>,
    val status: SpaceStatus?,
)

@Immutable
internal data class SpaceStatus(val text: String, val state: OrionJobState)

/** Spaces with open windows first, most recently used first; then idle projects in the order Orion lists them. */
internal fun spacesOf(shell: ShellState, projects: List<Project>): List<Space> {
    val open = shell.windows.filter { it.open }.groupBy { it.spaceId }
    val byId = projects.associateBy { it.id }
    fun space(id: String): Space {
        val project = byId[id]
        val windows = open[id].orEmpty()
        val job = windows.mapNotNull(shell::jobFor).filter { it.active && !it.idleSession || it.unresolved }.minByOrNull { it.priority }
        return Space(
            id = id,
            name = if (id == DRIVE_ID) "Orion drive" else project?.name ?: "Removed project",
            path = when {
                id == DRIVE_ID -> "~"
                id.startsWith(FOLDER_PREFIX) -> "~/" + id.removePrefix(FOLDER_PREFIX)
                else -> "Orion project"
            },
            root = project?.root,
            color = projects.tileColor(id),
            windows = windows,
            status = job?.let {
                SpaceStatus(when (it.state) {
                    OrionJobState.NeedsYou -> "Needs you"
                    OrionJobState.Failed -> "Failed"
                    OrionJobState.Interrupted -> "Stopped"
                    else -> "Working"
                }, it.state)
            },
        )
    }
    val live = shell.windows.filter { it.open }.map { it.spaceId }.distinct()
    val idle = projects.map { it.id }.filterNot { it == DRIVE_ID || it in open }
    return (live + idle).map(::space)
}

internal val ShellWindow.spaceId: String get() = projectId ?: DRIVE_ID

@Composable
internal fun SpaceTile(space: Space, size: Dp) {
    Box(Modifier.size(size).background(space.color, RoundedCornerShape(size * .28f)), contentAlignment = Alignment.Center) {
        if (space.id == DRIVE_ID) Icon(OrionIcons.Files, null, Modifier.size(size * .48f), tint = OrionColors.label)
        else Text(space.name.take(1).uppercase(), style = OrionType.sheetTitle.copy(fontSize = (size.value * .42f).sp), color = OrionColors.bg)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppTile(app: OsApp, icon: Dp, badge: OrionJobState?, open: () -> Unit, hold: (() -> Unit)?) {
    Column(Modifier.clip(OrionShapes.card)
        .combinedClickable(role = Role.Button, onLongClickLabel = if (hold == null) null else "Windows and spaces", onLongClick = hold, onClick = open)
        .semantics(mergeDescendants = true) { contentDescription = app.label }.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            AppGlyph(app, icon)
            if (badge != null) StateDot(badge, Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp), ring = OrionColors.bg)
        }
        Text(app.label.removeSuffix(" (Android)"), style = OrionType.body.copy(fontSize = 12.sp, lineHeight = 15.sp), color = OrionColors.label,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** Colour alone never carries a state: the row or tab it belongs to names it as well. */
@Composable
internal fun StateDot(state: OrionJobState, modifier: Modifier = Modifier, ring: Color = OrionColors.surface1) {
    val color = when (state) {
        OrionJobState.NeedsYou -> OrionColors.needsYou
        OrionJobState.Failed -> OrionColors.failed
        OrionJobState.Running -> OrionColors.accent
        OrionJobState.Finished -> OrionColors.finished
        OrionJobState.Interrupted -> OrionColors.interrupted
    }
    Box(modifier.zIndex(1f).size(11.dp).background(ring, CircleShape).padding(2.dp).background(color, CircleShape)
        .semantics { contentDescription = state.label })
}

/** An idle shell prompt is not work in progress. */
private val ShellJob.idleSession get() = isOpenEndedSession && state == OrionJobState.Running
