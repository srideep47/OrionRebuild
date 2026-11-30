package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlin.math.abs

@Composable
internal fun WindowShelf(shell: ShellState, w: ShellWindow, projects: List<Project>, overview: () -> Unit, launcher: () -> Unit,
                         activity: () -> Unit, home: () -> Unit, cycle: (Int) -> Unit, returnTo: () -> Unit) {
    val toHome by rememberUpdatedState(home)
    val switch by rememberUpdatedState(cycle)
    val ret = shell.windows.firstOrNull { it.id == shell.returnPoint?.windowId }
    val needs = shell.jobs.count { it.state == OrionJobState.NeedsYou }
    val failed = shell.jobs.count { it.state == OrionJobState.Failed }
    val neighbor = shell.openWindows.filter { it.id != w.id }.take(2).joinToString(", ") { it.title }
    val job = shell.jobFor(w)
    val glass = OrionColors.glass
    Row(Modifier.fillMaxWidth().background(OrionColors.bg)
        .pointerInput(Unit) {
            var dx = 0f
            var dy = 0f
            detectDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = {
                val threshold = 36.dp.toPx()
                if (-dy > threshold && -dy > abs(dx)) toHome()
                else if (abs(dx) > threshold && abs(dx) > abs(dy)) switch(if (dx < 0) 1 else -1)
            }) { change, drag ->
                dx += drag.x
                dy += drag.y
                change.consume()
            }
        }.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ShellIcon(OrionIcons.Overview, "All windows", overview, fill = glass)
        if (ret != null) {
            Row(Modifier.widthIn(max = 86.dp).height(44.dp).background(glass, RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = returnTo).semantics { contentDescription = "Return to ${ret.title}" }
                .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(OrionIcons.Return, null, Modifier.size(16.dp), tint = OrionColors.accent)
                ShellText(ret.title, size = 13, color = OrionColors.accent, bold = true)
            }
        }
        Row(Modifier.weight(1f).height(48.dp).background(glass, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = overview).semantics { contentDescription = "Current window, ${w.title}" }
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            ProjectMark(projects, w.projectId)
            Column(Modifier.weight(1f)) {
                ShellText(w.title, size = 15, color = OrionColors.label, bold = true)
                ShellText(projects.nameOf(w.projectId) + if (neighbor.isEmpty()) "" else " · swipe ‹ › for $neighbor", size = 12)
            }
            if (job != null) StatusGlyph(job.state, size = 15.dp)
        }
        if (ret == null) ShellIcon(OrionIcons.Add, "Open launcher", launcher, fill = glass)
        Row(Modifier.height(48.dp).widthIn(min = 44.dp).background(glass, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = activity).semantics { contentDescription = "Activity, $needs need attention, $failed failed" }
            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
            if (needs > 0) { StatusGlyph(OrionJobState.NeedsYou, size = 15.dp); ShellText("$needs", color = OrionColors.label, bold = true) }
            if (failed > 0) { StatusGlyph(OrionJobState.Failed, size = 15.dp); ShellText("$failed", color = OrionColors.label, bold = true) }
            if (needs == 0 && failed == 0) Icon(OrionIcons.Activity, null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
        }
    }
}
