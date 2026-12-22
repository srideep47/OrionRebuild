package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

@Composable
internal fun ColumnScope.WindowTargetPicker(
    verb: String,
    matches: List<ShellWindow>,
    activeId: String?,
    projects: List<Project>,
    adjustment: AdjustmentChoice?,
    cancel: () -> Unit,
    focus: (ShellWindow) -> Unit,
    select: (ShellWindow) -> Unit,
) {
    BackHandler(onBack = cancel)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$verb which window?", Modifier.weight(1f), style = OrionType.sheetTitle)
        PillButton("Cancel", cancel)
    }
    if (adjustment != null) {
        Text("Choose a floating window to apply the new bounds.", style = OrionType.secondary)
    }
    Spacer(Modifier.height(8.dp))
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()
        .clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
        itemsIndexed(matches, key = { _, candidate -> candidate.id }) { index, candidate ->
            val project = projects.firstOrNull { it.id == candidate.assistantProjectId }
            val location = if (candidate.id == activeId) "Focused" else candidate.conversationLocation
            val preview = remember(adjustment, candidate) { adjustment?.preview(candidate) }
            val context = listOfNotNull(project?.name, location, candidate.id.take(8)).joinToString(" \u00b7 ")
            OrionRow(candidate.title,
                subtitle = if (preview == null) context else context + "\n" + preview.description,
                divider = index < matches.lastIndex,
                trailing = if (adjustment != null && candidate.id !in adjustment.onScreen) {
                    { PillButton("Focus", { focus(candidate) }, style = PillStyle.Tinted) }
                } else null,
                onClick = if (preview?.enabled == false) null else ({ select(candidate) }))
        }
    }
}
