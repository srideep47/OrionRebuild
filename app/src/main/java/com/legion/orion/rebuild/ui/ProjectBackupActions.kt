package com.legion.orion.rebuild.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project

@Composable
internal fun ProjectBackupActions(state: WorkspaceUiState, model: WorkspaceViewModel) {
    var sourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { file = it }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file = it }
    val entries = state.projects.filter { it.id != DRIVE_ID }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("Back up project", { choosing = true }, enabled = !state.creating && entries.isNotEmpty())
        PillButton("Restore encrypted project", { sourceId = null; restore.launch(arrayOf("*/*")) }, enabled = !state.creating)
    }
    if (choosing) BackupProjectPicker(entries, { choosing = false }) { project ->
        if (choosing && !state.creating) {
            choosing = false
            sourceId = project.id
            create.launch(project.name.replace('/', '-') + ".orion")
        }
    }
    file?.let { uri ->
        key(uri, sourceId) {
            BackupPassphraseSheet(sourceId == null, !state.creating, { file = null }) { name, password ->
                if (file == uri && !state.creating) {
                    file = null
                    model.transferBackup(uri, sourceId, name, password.toCharArray())
                }
            }
        }
    }
}

@Composable
internal fun BackupProjectPicker(entries: List<Project>, dismiss: () -> Unit, choose: (Project) -> Unit) {
    OrionSheet("Choose a project", dismiss) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(entries, key = { it.id }) { project ->
                OrionRow(project.name, subtitle = project.id.removePrefix("dir:"), onClick = { choose(project) })
            }
        }
        TextButton(dismiss) { Text("Cancel") }
    }
}

@Composable
internal fun BackupPassphraseSheet(
    restoring: Boolean, enabled: Boolean, dismiss: () -> Unit, transfer: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val title = if (restoring) "Restore a new copy" else "Encrypt project"
    // In landscape the keyboard can leave less than one field between fixed actions and title.
    // Keep the focused editor, title and actions in a single scrollable area.
    OrionSheet(title, dismiss, showTitle = false) {
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = OrionType.sheetTitle)
            if (restoring) {
                Text("Restore only trusted backups. Files can include Git hooks, secrets and commands.")
                OrionField(name, { name = it }, "New project name")
            } else {
                Text("Includes Git history, private files and saved commands. Stop project writers first. Use a unique passphrase of 12 or more characters. Lost passwords cannot be recovered.")
            }
            OrionField(password, { password = it }, "Passphrase", password = true)
            if (!restoring) OrionField(confirmation, { confirmation = it }, "Repeat passphrase", password = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(dismiss) { Text("Cancel") }
                TextButton({ transfer(name.trim(), password) }, enabled = enabled && password.length >= 12 &&
                    (if (restoring) name.trim().length in 1..80 else password == confirmation)) {
                    Text(if (restoring) "Restore" else "Encrypt")
                }
            }
        }
    }
}
