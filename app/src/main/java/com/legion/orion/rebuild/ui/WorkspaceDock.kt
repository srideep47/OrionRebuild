package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun WorkspaceDock(active: Panel, vertical: Boolean, select: (Panel) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        if (vertical) {
            Column(
                Modifier.width(72.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                    .selectableGroup().padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (panel in Panel.entries) DockItem(panel, active, select, Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
        } else {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup().padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (panel in Panel.entries) DockItem(panel, active, select, Modifier.weight(1f).heightIn(min = 52.dp))
            }
        }
    }
}

@Composable
private fun DockItem(panel: Panel, active: Panel, select: (Panel) -> Unit, modifier: Modifier) {
    val selected = panel == active
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.clip(shape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .border(1.dp, if (selected) colors.primary else Color.Transparent, shape)
            .selectable(selected, role = Role.Tab, onClick = { select(panel) })
            .semantics { contentDescription = panel.label }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(panel.icon), contentDescription = null, modifier = Modifier.size(21.dp), tint = tint)
        Text(
            panel.label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall,
            color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
