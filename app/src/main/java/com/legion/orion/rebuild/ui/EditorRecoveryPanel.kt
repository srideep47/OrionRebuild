package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorRecoveryPanel(
    document: WorkspaceDocument,
    retry: () -> Unit,
    restore: () -> Unit,
    saveCopy: () -> Unit,
    discard: () -> Unit,
) {
    val recovered = document.recovery ?: return
    var previewDisk by remember(document.relativePath) { mutableStateOf(false) }
    var confirmDiscard by remember(document.relativePath, recovered) { mutableStateOf(false) }
    val unavailable = recovered.text == null
    val text = if (previewDisk) document.savedText else recovered.text ?: document.savedText
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (unavailable) "Draft unavailable" else if (recovered.diskChanged) "File changed on disk" else "Recover unsaved edits?",
            style = OrionType.sheetTitle)
        Text(document.relativePath, style = OrionType.rowTitle)
        Text(if (unavailable)
            "Orion could not read the encrypted draft. You can preview the saved file below. Retry before discarding any unsaved work."
            else if (recovered.diskChanged)
            "The draft was based on an older version. Save a separate text copy to keep both versions."
            else "Restore the draft in the editor. Your file stays unchanged until you save.",
            style = OrionType.secondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (unavailable) PillButton("Retry recovery", retry, style = PillStyle.Primary)
            else if (!recovered.diskChanged) PillButton("Restore edits", restore, style = PillStyle.Primary)
            if (!unavailable) PillButton("Save a copy", saveCopy, style = if (recovered.diskChanged) PillStyle.Primary else PillStyle.Tinted)
            PillButton("Discard draft", { confirmDiscard = true })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (unavailable || previewDisk) "On disk" else "Recovered draft", style = OrionType.rowTitle)
            if (!unavailable) PillButton(if (previewDisk) "View draft" else "View disk", { previewDisk = !previewDisk })
        }
        SelectionContainer {
            Text(text.take(4096).ifEmpty { "(empty)" }, style = OrionType.code,
                modifier = Modifier.fillMaxWidth().background(OrionColors.surface2).padding(12.dp))
        }
        if (text.length > 4096) Text("Preview limited to 4,096 characters.", style = OrionType.secondary)
    }
    if (confirmDiscard) OrionAlert("Discard recovered edits?", { confirmDiscard = false }, listOf(
        AlertAction("Cancel", {}),
        AlertAction("Discard", discard, destructive = true),
    ), message = "This deletes the recovery draft. The file on disk stays unchanged.")
}
