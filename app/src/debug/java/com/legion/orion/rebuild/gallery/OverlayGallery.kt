package com.legion.orion.rebuild.gallery

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.*

@Composable
internal fun OverlayGallery() {
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf<String?>(null) }
    var lastAction by rememberSaveable { mutableStateOf("") }
    var returnChip by rememberSaveable { mutableStateOf(true) }
    val inset = Modifier.padding(horizontal = 12.dp)
    SectionHeader("Sheets and menus", inset)
    Row(inset, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("Activity", { showSheet = true }, style = PillStyle.Primary)
        for (name in listOf("Window menu", "Desk menu")) {
            Box {
                PillButton(name, { menu = name })
                if (menu == name) {
                    val compact = name == "Desk menu"
                    val actions = if (compact) {
                        listOf(
                            OrionMenuAction("Send selection to agent", { lastAction = "Send selection" }, shortcut = "Ctrl Shift L"),
                            OrionMenuAction("Ask a new agent…", { lastAction = "Ask a new agent" }, shortcut = "Ctrl Shift A", dividerAfter = true),
                            OrionMenuAction("Show Git blame", { lastAction = "Show Git blame" }),
                            OrionMenuAction("Open terminal here", { lastAction = "Open terminal here" }, shortcut = "Ctrl `"),
                            OrionMenuAction("Copy", { lastAction = "Copy" }, shortcut = "Ctrl C"),
                        )
                    } else {
                        listOf(
                            OrionMenuAction("Open", { lastAction = "Open" }, OrionIcons.OpenWindow),
                            OrionMenuAction("Open beside current", { lastAction = "Open beside current" }, OrionIcons.Split),
                            OrionMenuAction("Review diff", { lastAction = "Review diff" }, OrionIcons.ReviewDiff),
                            OrionMenuAction("Pin to shelf", { lastAction = "Pin to shelf" }, OrionIcons.Pin, dividerAfter = true),
                            OrionMenuAction("Close window", { lastAction = "Close window" }, OrionIcons.CloseWindow,
                                subtitle = "The job keeps running"),
                            OrionMenuAction("Stop job…", { lastAction = "Stop job" }, OrionIcons.StopJob,
                                subtitle = "Ends the process", destructive = true),
                            OrionMenuAction("Stop and close…", { lastAction = "Stop and close" }, destructive = true),
                        )
                    }
                    OrionContextMenu(actions, onDismiss = { menu = null }, compact = compact)
                }
            }
        }
    }
    SectionHeader("Key bars", inset)
    SegmentedControl(listOf("With return point", "Without return point"), if (returnChip) 0 else 1, { returnChip = it == 0 }, inset)
    OrionKeyTool.entries.forEach { tool ->
        val title = when (tool) {
            OrionKeyTool.Terminal -> "Terminal"
            OrionKeyTool.Editor -> "Editor"
            OrionKeyTool.Agent -> "Agent"
        }
        Text(title, inset, style = OrionType.rowTitle)
        KeyBar(tool, title, onSwitchWindow = { lastAction = "Switch window" }, onHide = { lastAction = "Hide keyboard" },
            onKey = { stroke ->
                lastAction = listOfNotNull("Ctrl".takeIf { stroke.ctrl }, "Alt".takeIf { stroke.alt }, stroke.key).joinToString(" + ")
            },
            returnTitle = "Preview".takeIf { returnChip }, onReturn = { returnChip = false; lastAction = "Return to Preview" },
            windowIcon = {
                ProjectTile("P", OrionColors.projectColors[if (tool == OrionKeyTool.Agent) 0 else 1], size = TileSize.KeyBar)
            },
            suggestions = if (tool == OrionKeyTool.Terminal) listOf("git status", "git diff") else emptyList(),
        )
    }
    if (lastAction.isNotEmpty()) Text("Selected · $lastAction", inset, style = OrionType.secondary)
    if (showSheet) {
        var selected by rememberSaveable { mutableIntStateOf(0) }
        // The segment's 44 dp touch target already contributes 5 dp above and below its track.
        OrionSheet("Activity", onDismiss = { showSheet = false }, headerGap = 5.dp) {
            SegmentedControl(listOf("Attention", "Running", "Finished"), selected, { selected = it })
            Spacer(Modifier.height(7.dp))
            ListCard(color = OrionColors.surface2) {
                OrionRow(listOf("No jobs need attention", "No running jobs", "No finished jobs")[selected])
            }
        }
    }
}
