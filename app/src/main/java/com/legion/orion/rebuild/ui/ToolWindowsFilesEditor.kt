package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Ubuntu-grade Files (Places, Grid/List, Multi-select, Copy/Move/Zip/Extract/Export/Trash)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FilesWindow(
    state: ProjectState,
    model: WorkspaceViewModel,
    projects: List<Project>,
    projectId: String?,
    window: ShellWindow? = LocalActionWindow.current,
) {
    val origin = window
    val projectName = projects.nameOf(projectId)
    var query by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf("files") } // "files", "changed", "trash"
    var gridView by rememberSaveable { mutableStateOf(false) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addMenu by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var deleteConfirm by remember { mutableStateOf<List<WorkspaceEntry>?>(null) }
    var transferAction by remember { mutableStateOf<Pair<String, List<WorkspaceEntry>>?>(null) } // "copy" or "move"
    var pendingExportPath by remember { mutableStateOf<String?>(null) }
    var actionsFor by remember { mutableStateOf<String?>(null) }
    var trashItems by remember { mutableStateOf<List<String>>(emptyList()) }

    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.importFiles(uris, origin)
    }
    val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.importFolder(uri, origin)
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val rel = pendingExportPath
        pendingExportPath = null
        if (uri != null && rel != null) model.exportFileToAndroid(rel, uri, origin)
    }

    LaunchedEffect(Unit) { if (state.gitStatus.isBlank()) model.refreshGit(origin = origin) }
    LaunchedEffect(filterMode, state.entries) {
        if (filterMode == "trash") trashItems = model.listTrash(origin)
    }

    val git = remember(state.gitStatus) { parseGitStatus(state.gitStatus) }
    val changes = remember(git) { git.files.associateBy { it.path.trimEnd('/') } }
    val openRoot = {
        filterMode = "files"
        model.openEntry(WorkspaceEntry(projectName, true, ""), origin = origin)
    }
    val selectedEntries = state.entries.filter { it.relativePath in selectedPaths }

    Column(Modifier.fillMaxSize()) {
        val launch = LocalLaunch.current
        var openHere by remember { mutableStateOf(false) }
        val locationText = "~/" + listOfNotNull(
            projectId?.takeIf { it.startsWith("dir:") }?.removePrefix("dir:"),
            state.directory.ifEmpty { null },
        ).joinToString("/")
        ToolTitle("Files", locationText, monoSubtitle = true) {
            if (launch != null) Box {
                ShellIcon(OrionIcons.Terminal, "Open this folder in an app", { openHere = true }, fill = Color.Transparent)
                if (openHere) OrionContextMenu(buildList {
                    add(OrionMenuAction("Open in Terminal", {
                        openHere = false
                        model.folderAt(projectId, state.directory)?.let { launch(WindowType.Terminal, it.id, null, false) }
                    }, OrionIcons.Terminal))
                    add(OrionMenuAction("Open in Editor", {
                        openHere = false
                        model.folderAt(projectId, state.directory)?.let { launch(WindowType.Editor, it.id, null, false) }
                    }, OrionIcons.Editor))
                    add(OrionMenuAction("New Files window here", {
                        openHere = false
                        model.folderAt(projectId, state.directory)?.let { launch(WindowType.Files, it.id, null, false) }
                    }, OrionIcons.Files, dividerAfter = true))
                    listOf(Agent.Claude, Agent.Codex, Agent.Antigravity, Agent.Gemini, Agent.Grok).forEach { agent ->
                        add(OrionMenuAction("Open with ${agent.label.removeSuffix(" CLI")}", {
                            openHere = false
                            model.folderAt(projectId, state.directory)?.let { launch(WindowType.Agent, it.id, agent.name, false) }
                        }, OrionIcons.AgentTools))
                    }
                }, { openHere = false })
            }
            ShellIcon(OrionIcons.SelectFiles, "Select multiple", {
                selectMode = !selectMode
                if (!selectMode) selectedPaths = emptySet()
            }, fill = if (selectMode) OrionColors.accentTint else Color.Transparent)
            ShellIcon(OrionIcons.Overview, if (gridView) "List view" else "Grid view", { gridView = !gridView },
                fill = if (gridView) OrionColors.surface2 else Color.Transparent)
            ShellIcon(OrionIcons.Reload, "Refresh", { model.refreshFiles(origin = origin); model.refreshGit(origin = origin) },
                fill = Color.Transparent)
            Box {
                ShellIcon(OrionIcons.Add, "New file or folder", { addMenu = true }, fill = Color.Transparent)
                if (addMenu) OrionContextMenu(listOf(
                    OrionMenuAction("New file", { create = "New file" }, OrionIcons.Editor),
                    OrionMenuAction("New folder", { create = "New folder" }, OrionIcons.Files),
                    OrionMenuAction("Import from phone", { importFiles.launch(arrayOf("*/*")) }, OrionIcons.Download),
                    OrionMenuAction("Copy folder from phone", { importFolder.launch(null) }, OrionIcons.Download),
                ), { addMenu = false })
            }
        }

        // Places & quick locations strip
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToolChip(projectName, openRoot, selected = filterMode == "files" && state.directory.isEmpty(),
                leading = { ProjectMark(projects, projectId, TileSize.Overview) })
            if (projectId == DRIVE_ID) {
                listOf("Projects", "Documents", "Downloads").forEach { topDir ->
                    ToolChip(topDir, {
                        filterMode = "files"
                        model.openEntry(WorkspaceEntry(topDir, true, topDir), origin = origin)
                    }, selected = filterMode == "files" && (state.directory == topDir || state.directory.startsWith("$topDir/")))
                }
            }
            ToolChip("Changed ${git.files.size}", {
                filterMode = if (filterMode == "changed") "files" else "changed"
            }, selected = filterMode == "changed")
            ToolChip("Trash", {
                filterMode = if (filterMode == "trash") "files" else "trash"
            }, selected = filterMode == "trash")
            ToolChip("Import", { importFiles.launch(arrayOf("*/*")) })
        }

        if (filterMode == "files") {
            val parts = state.directory.split('/').filter(String::isNotEmpty)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Crumb(projectName, parts.isEmpty(), openRoot)
                parts.forEachIndexed { i, part ->
                    Text("  /  ", style = OrionType.code.copy(color = OrionColors.secondaryLabel))
                    Crumb(part, i == parts.lastIndex) {
                        model.openEntry(WorkspaceEntry(part, true, parts.take(i + 1).joinToString("/")), origin = origin)
                    }
                }
            }
        } else Spacer(Modifier.height(6.dp))

        if (selectMode && selectedEntries.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                    .background(OrionColors.surface2).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${selectedEntries.size} selected", style = OrionType.rowTitle.copy(fontSize = 13.sp, color = OrionColors.accentText),
                    modifier = Modifier.padding(horizontal = 6.dp))
                PillButton("Copy", { transferAction = "copy" to selectedEntries })
                PillButton("Move", { transferAction = "move" to selectedEntries })
                PillButton("Zip", { model.compressEntries(selectedEntries, origin); selectMode = false; selectedPaths = emptySet() })
                if (selectedEntries.size == 1 && !selectedEntries.first().isDirectory) {
                    PillButton("Export", {
                        val f = selectedEntries.first()
                        pendingExportPath = f.relativePath
                        exportFile.launch(f.name)
                    })
                }
                PillButton("Trash", { deleteConfirm = selectedEntries }, style = PillStyle.Destructive)
                PillButton("Done", { selectMode = false; selectedPaths = emptySet() })
            }
        }

        if (filterMode == "trash") {
            Pane(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize()) {
                    if (trashItems.isEmpty()) item {
                        Text("Trash is empty.", Modifier.padding(18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
                    }
                    itemsIndexed(trashItems, key = { _, t -> t }) { i, name ->
                        val display = name.substringAfter('_', name)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(OrionIcons.Delete, null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
                            Text(display, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            PillButton("Restore", {
                                model.restoreTrash(name, origin)
                                trashItems = trashItems.filterNot { it == name }
                            }, style = PillStyle.Tinted)
                        }
                        if (i < trashItems.lastIndex) RowDivider(44)
                    }
                }
            }
        } else {
            val rows = if (filterMode == "changed") git.files.map {
                WorkspaceEntry(it.path.trimEnd('/').substringAfterLast('/'), it.path.endsWith("/"), it.path.trimEnd('/'))
            } else state.entries
            val needle = query.trim()
            val shown = rows.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }

            val onTapEntry: (WorkspaceEntry) -> Unit = { entry ->
                if (selectMode) {
                    selectedPaths = if (entry.relativePath in selectedPaths) selectedPaths - entry.relativePath
                    else selectedPaths + entry.relativePath
                } else {
                    model.openEntry(entry, origin = origin)
                }
            }

            if (gridView) {
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
                    if (shown.isEmpty()) {
                        EmptyFilesNote(needle, filterMode == "changed")
                    } else {
                        LazyVerticalGrid(
                            GridCells.Adaptive(104.dp),
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(shown, key = { it.relativePath }) { entry ->
                                val picked = entry.relativePath in selectedPaths
                                Column(
                                    Modifier.clip(RoundedCornerShape(14.dp))
                                        .background(if (picked) OrionColors.accentTint else OrionColors.surface2)
                                        .combinedClickable(onClick = { onTapEntry(entry) }, onLongClick = { actionsFor = entry.relativePath })
                                        .padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (entry.isDirectory) {
                                        Icon(OrionIcons.Files, null, Modifier.size(34.dp), tint = OrionColors.accentText)
                                    } else {
                                        val (label, color) = fileBadge(entry.name)
                                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(OrionColors.surface3),
                                            contentAlignment = Alignment.Center) {
                                            Text(label, style = OrionType.code.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color)
                                        }
                                    }
                                    Text(entry.name, style = OrionType.body.copy(fontSize = 12.5.sp), color = OrionColors.label,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1),
                    state = windowListState("files:" + state.directory, ready = state.entries.isNotEmpty()),
                ) {
                    if (shown.isEmpty()) item { EmptyFilesNote(needle, filterMode == "changed") }
                    itemsIndexed(shown, key = { _, e -> e.relativePath }) { i, entry ->
                        Column(Modifier.animateItem(OrionMotion.enter(145), OrionMotion.move(170), OrionMotion.exit(120))) {
                            Box {
                                val picked = entry.relativePath in selectedPaths
                                FileRow(
                                    entry = entry,
                                    changes = changes,
                                    showPath = filterMode == "changed",
                                    selectMode = selectMode,
                                    selected = picked,
                                    open = { onTapEntry(entry) },
                                    actions = { actionsFor = entry.relativePath },
                                )
                                if (actionsFor == entry.relativePath) {
                                    val isZip = !entry.isDirectory && entry.name.endsWith(".zip", ignoreCase = true)
                                    OrionContextMenu(buildList {
                                        add(OrionMenuAction(if (entry.isDirectory) "Open folder" else "Open in Editor",
                                            { model.openEntry(entry, origin = origin) }, OrionIcons.OpenWindow))
                                        if (!entry.isDirectory) {
                                            add(OrionMenuAction("Open beside Files", { model.openFileInEditor(entry.relativePath, origin, beside = true) }, OrionIcons.Split))
                                            add(OrionMenuAction("Export to Android", {
                                                pendingExportPath = entry.relativePath
                                                exportFile.launch(entry.name)
                                            }, OrionIcons.Share))
                                        }
                                        if (isZip) add(OrionMenuAction("Extract archive here", { model.extractEntry(entry, origin) }, OrionIcons.Archive))
                                        add(OrionMenuAction("Compress to .zip", { model.compressEntries(listOf(entry), origin) }, OrionIcons.Archive))
                                        add(OrionMenuAction("Copy to…", { transferAction = "copy" to listOf(entry) }, OrionIcons.Copy))
                                        add(OrionMenuAction("Move to…", { transferAction = "move" to listOf(entry) }, OrionIcons.MoveFiles))
                                        add(OrionMenuAction("Rename", { rename = entry }, OrionIcons.Editor, dividerAfter = true))
                                        add(OrionMenuAction("Move to Trash", { deleteConfirm = listOf(entry) }, OrionIcons.Delete, destructive = true))
                                    }, { actionsFor = null })
                                }
                            }
                            if (i < shown.lastIndex) RowDivider()
                        }
                    }
                }
            }
        }
        SearchBox(query, { query = it }, "Search names in $projectName", Modifier.fillMaxWidth().padding(vertical = 6.dp))
    }

    create?.let { title ->
        TextPrompt(title, "Name", "Create", { create = null }, code = true) {
            create = null
            model.newEntry(it, title == "New folder", origin = origin)
        }
    }
    rename?.let { entry ->
        TextPrompt("Rename ${entry.name}", "New name", "Rename", { rename = null }, code = true) {
            rename = null
            model.rename(entry, it, origin = origin)
        }
    }
    deleteConfirm?.let { list ->
        val label = if (list.size == 1) list.first().name else "${list.size} items"
        OrionAlert("Move $label to Trash?", { deleteConfirm = null }, listOf(
            AlertAction("Cancel", {}),
            AlertAction("Move to Trash", {
                model.trashEntries(list, origin)
                selectMode = false
                selectedPaths = emptySet()
            }, destructive = true),
        ), message = "You can restore items later from the Trash tab.")
    }
    transferAction?.let { (mode, list) ->
        var destinations by remember { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(Unit) {
            destinations = withContext(Dispatchers.IO) {
                listOf("") + state.entries.filter { it.isDirectory }.map { it.relativePath } + model.driveFolders().filter { projectId == DRIVE_ID }
            }.distinct()
        }
        OrionSheet("${if (mode == "copy") "Copy" else "Move"} ${list.size} item(s) to…", { transferAction = null }) {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ListCard(color = OrionColors.surface2) {
                    destinations.forEachIndexed { idx, dest ->
                        OrionRow(if (dest.isEmpty()) "$projectName root (~)" else "~/$dest",
                            divider = idx < destinations.lastIndex,
                            onClick = {
                                transferAction = null
                                if (mode == "copy") model.copyEntries(list, dest, origin)
                                else model.moveEntries(list, dest, origin)
                                selectMode = false
                                selectedPaths = emptySet()
                            })
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyFilesNote(needle: String, changedOnly: Boolean) {
    Text(
        when {
            needle.isNotEmpty() -> "Nothing here matches “$needle”."
            changedOnly -> "No changes. Edits you and your agents make appear here."
            else -> "This folder is empty."
        },
        Modifier.padding(18.dp),
        style = OrionType.secondary.copy(fontSize = 15.sp),
    )
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clickable(enabled = !current, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        style = OrionType.code.copy(fontSize = 14.sp, color = if (current) OrionColors.label else OrionColors.accentText),
        maxLines = 1,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: WorkspaceEntry,
    changes: Map<String, GitFile>,
    showPath: Boolean,
    selectMode: Boolean,
    selected: Boolean,
    open: () -> Unit,
    actions: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .background(if (selected) OrionColors.accentTint else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = open, onLongClickLabel = "File actions", onLongClick = actions)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selectMode) {
            Box(
                Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
                    .then(if (selected) Modifier.background(OrionColors.accentFill) else Modifier.border(2.dp, OrionColors.surface4, RoundedCornerShape(6.dp))),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(OrionIcons.Check, null, Modifier.size(14.dp), tint = Color.White)
            }
        }
        if (entry.isDirectory) {
            Box(Modifier.width(28.dp)) { Icon(OrionIcons.Files, null, Modifier.size(22.dp), tint = OrionColors.accentText) }
        } else {
            val (label, color) = fileBadge(entry.name)
            Text(label, Modifier.width(28.dp), style = OrionType.code.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color, maxLines = 1)
        }
        Text(
            if (showPath) entry.relativePath else entry.name,
            Modifier.weight(1f),
            style = if (entry.isDirectory) OrionType.body.copy(fontSize = 16.sp) else OrionType.code.copy(fontSize = 14.5.sp),
            color = OrionColors.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.isDirectory) {
            val inside = changes.keys.count { it.startsWith(entry.relativePath + "/") }
            if (inside > 0) Text("$inside changed", style = OrionType.secondary.copy(fontSize = 13.sp, color = OrionColors.needsYouText))
            Text("›", style = OrionType.body.copy(fontSize = 22.sp, color = OrionColors.secondaryLabel))
        } else changes[entry.relativePath]?.let { change ->
            Text(change.letter, style = OrionType.code.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = letterColor(change.letter))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Independent Multi-Tab Code Editor

@Composable
internal fun EditorWindow(
    state: ProjectState,
    model: WorkspaceViewModel,
    projectName: String,
    window: ShellWindow? = LocalActionWindow.current,
) {
    val origin = window
    val context = LocalContext.current
    val launch = LocalLaunch.current
    val view = LocalView.current
    val nav = LocalWindowNav.current
    val tabs = state.openDocuments.ifEmpty { listOfNotNull(state.document) }
    val document = state.document

    var discardTab by remember { mutableStateOf<WorkspaceDocument?>(null) }
    var findOpen by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var replaceQuery by rememberSaveable { mutableStateOf("") }
    var wrapLines by rememberSaveable { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val canTogglePreview = document != null && !document.isBinary && document.format in setOf(
        PreviewFormat.Markdown, PreviewFormat.CsvTable, PreviewFormat.Svg, PreviewFormat.Html,
    )
    var previewTab by rememberSaveable(document?.relativePath) {
        mutableStateOf(
            document != null && (document.isBinary || document.format in setOf(
                PreviewFormat.Markdown, PreviewFormat.CsvTable, PreviewFormat.Svg, PreviewFormat.Html,
            ))
        )
    }

    if (document == null) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface2),
                contentAlignment = Alignment.Center) {
                Icon(OrionIcons.Editor, null, Modifier.size(30.dp), tint = OrionColors.agentChangeText)
            }
            Spacer(Modifier.height(14.dp))
            Text("Editor", style = OrionType.sheetTitle)
            Spacer(Modifier.height(6.dp))
            Text("Open any code or text file from Files to edit with tabs, line markers, Find & Replace, and agent handoff.",
                style = OrionType.secondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Open Files", { launch?.invoke(WindowType.Files, origin?.projectId ?: DRIVE_ID, null, false) }, style = PillStyle.Primary)
                PillButton("Open beside Files", {
                    launch?.invoke(WindowType.Files, origin?.projectId ?: DRIVE_ID, null, false)
                }, style = PillStyle.Tinted)
            }
        }
        return
    }

    val closeTab: (WorkspaceDocument) -> Unit = { doc ->
        if (doc.isDirty) discardTab = doc else model.closeEditorTab(doc.relativePath, origin)
    }
    BackHandler(enabled = findOpen || document.isDirty) {
        if (findOpen) findOpen = false else closeTab(document)
    }

    var value by remember(document.relativePath) { mutableStateOf(TextFieldValue(document.text)) }
    LaunchedEffect(document.text) {
        if (value.text != document.text) {
            val end = minOf(value.selection.end, document.text.length)
            value = TextFieldValue(document.text, TextRange(end))
        }
    }
    val history = remember(document.relativePath) { ArrayDeque<TextFieldValue>() }
    val redoHistory = remember(document.relativePath) { ArrayDeque<TextFieldValue>() }
    fun change(next: TextFieldValue, clearRedo: Boolean = true) {
        if (next.text != value.text) {
            history.addLast(value)
            if (history.size > 200) history.removeFirst()
            if (clearRedo) redoHistory.clear()
            model.edit(next.text, origin = origin)
        }
        value = next
    }
    fun undo() {
        history.removeLastOrNull()?.let { prev ->
            redoHistory.addLast(value)
            value = prev
            model.edit(prev.text, origin = origin)
        }
    }
    fun redo() {
        redoHistory.removeLastOrNull()?.let { next ->
            history.addLast(value)
            value = next
            model.edit(next.text, origin = origin)
        }
    }

    val keyboard = rememberKeyboardVisible()
    val name = document.relativePath.substringAfterLast('/')
    Column(Modifier.fillMaxSize()) {
        // Multi-file tab bar + actions
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val active = tab.relativePath == document.relativePath
                    Row(
                        Modifier.height(38.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) OrionColors.surface2 else OrionColors.surface1)
                            .clickable { model.selectEditorTab(tab.relativePath, origin) }
                            .padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            tab.relativePath.substringAfterLast('/'),
                            style = OrionType.code.copy(fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                            color = if (active) OrionColors.label else OrionColors.secondaryLabel,
                            maxLines = 1,
                        )
                        if (tab.isDirty) Box(Modifier.size(7.dp).background(OrionColors.accentText, CircleShape))
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).clickable { closeTab(tab) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OrionIcons.CloseWindow, "Close ${tab.relativePath}", Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
                        }
                    }
                }
            }
            if (canTogglePreview) {
                SegmentedControl(
                    listOf("Preview", "Code"),
                    if (previewTab) 0 else 1,
                    { previewTab = it == 0 },
                    Modifier.width(128.dp),
                    trackColor = OrionColors.surface2,
                    segmentHeight = 32.dp,
                )
            }
            if (document.isDirty) PillButton("Save", { model.save(origin = origin) }, style = PillStyle.Primary)
            if (!document.isBinary && (!canTogglePreview || !previewTab)) {
                ShellIcon(OrionIcons.Find, "Find & Replace", { findOpen = !findOpen },
                    fill = if (findOpen) OrionColors.accentTint else Color.Transparent, side = 36.dp, size = 18.dp)
            }
            ShellIcon(OrionIcons.AgentTools, "Ask Agent", {
                val curLine = value.text.take(value.selection.start).count { it == '\n' } + 1
                val suffix = if (document.isBinary) "." else " around line $curLine."
                model.handoffToAgent("Please review `${document.relativePath}`$suffix", origin)
            }, fill = Color.Transparent, side = 36.dp, size = 18.dp)
            Box {
                ShellIcon(OrionIcons.More, "Editor actions", { menu = true }, fill = Color.Transparent, side = 36.dp, size = 18.dp)
                if (menu) OrionContextMenu(buildList {
                    if (!document.isBinary) {
                        add(OrionMenuAction("Save", { model.save(origin = origin) }, OrionIcons.Check))
                        add(OrionMenuAction("Undo", { undo() }, OrionIcons.Return))
                        add(OrionMenuAction("Redo", { redo() }, OrionIcons.Redo))
                        add(OrionMenuAction(if (wrapLines) "Disable line wrap" else "Enable line wrap", { wrapLines = !wrapLines }, dividerAfter = true))
                    }
                    document.file?.let { backing ->
                        add(OrionMenuAction("Open with Android app", { model.openExternal(backing) }, OrionIcons.OpenWindow))
                        add(OrionMenuAction("Share file", { model.shareWorkspaceFile(backing) }, OrionIcons.Download, dividerAfter = true))
                    }
                    add(OrionMenuAction("Open Git Diff", { launch?.invoke(WindowType.Git, origin?.projectId ?: DRIVE_ID, null, false) }, OrionIcons.Git))
                    add(OrionMenuAction("Open Files", { launch?.invoke(WindowType.Files, origin?.projectId ?: DRIVE_ID, null, false) }, OrionIcons.Files, dividerAfter = true))
                    add(OrionMenuAction("Close tab", { closeTab(document) }, OrionIcons.CloseWindow))
                }, { menu = false })
            }
        }

        if (findOpen && !document.isBinary) {
            val matchCount = remember(findQuery, value.text) {
                if (findQuery.isEmpty()) 0
                else value.text.windowed(findQuery.length).count { it == findQuery }
            }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                    .background(OrionColors.surface2).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OrionField(findQuery, { findQuery = it }, "Find", Modifier.weight(1f), mono = true, fill = OrionColors.surface1)
                    Text("$matchCount", style = OrionType.secondary, modifier = Modifier.padding(horizontal = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OrionField(replaceQuery, { replaceQuery = it }, "Replace with", Modifier.weight(1f), mono = true, fill = OrionColors.surface1)
                    PillButton("One", {
                        val idx = value.text.indexOf(findQuery)
                        if (idx >= 0) {
                            val updated = value.text.replaceRange(idx, idx + findQuery.length, replaceQuery)
                            change(TextFieldValue(updated, TextRange(idx + replaceQuery.length)))
                        }
                    }, enabled = findQuery.isNotEmpty() && matchCount > 0)
                    PillButton("All", {
                        val updated = value.text.replace(findQuery, replaceQuery)
                        change(TextFieldValue(updated, TextRange(minOf(value.selection.start, updated.length))))
                    }, enabled = findQuery.isNotEmpty() && matchCount > 0, style = PillStyle.Primary)
                }
            }
        }

        Text((listOf(projectName) + document.relativePath.split('/')).joinToString(" / "),
            Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
            style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.secondaryLabel), maxLines = 1, overflow = TextOverflow.Ellipsis)

        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
            val backingFile = document.file
            when {
                document.isBinary && backingFile == null ->
                    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                        Text("File unavailable on disk.", style = OrionType.secondary)
                    }
                document.isBinary && document.format == PreviewFormat.Spreadsheet && backingFile != null ->
                    Box(Modifier.fillMaxSize().padding(10.dp)) {
                        BinarySpreadsheetLoader(backingFile) { model.openExternal(backingFile) }
                    }
                document.isBinary && document.format == PreviewFormat.Document && backingFile != null ->
                    Box(Modifier.fillMaxSize().padding(10.dp)) {
                        BinaryDocxLoader(backingFile) { model.openExternal(backingFile) }
                    }
                document.isBinary && document.format == PreviewFormat.Presentation && backingFile != null ->
                    Box(Modifier.fillMaxSize().padding(10.dp)) {
                        BinaryPptxLoader(backingFile) { model.openExternal(backingFile) }
                    }
                document.isBinary && document.format == PreviewFormat.Pdf && backingFile != null ->
                    Box(Modifier.fillMaxSize().padding(10.dp)) {
                        PdfDocumentViewer(backingFile) { model.openExternal(backingFile) }
                    }
                document.isBinary && document.format == PreviewFormat.Image && backingFile != null ->
                    Box(Modifier.fillMaxSize().padding(10.dp)) {
                        ImageDocumentViewer(backingFile)
                    }
                document.isBinary && backingFile != null ->
                    BinaryFileSummaryView(
                        file = backingFile,
                        format = document.format,
                        onOpenAndroid = { model.openExternal(backingFile) },
                        onShare = { model.shareWorkspaceFile(backingFile) },
                        onInstallApk = if (document.format == PreviewFormat.Apk) ({ model.installApkFile(backingFile) }) else null,
                    )
                canTogglePreview && previewTab -> when (document.format) {
                    PreviewFormat.Markdown -> Box(Modifier.fillMaxSize().padding(10.dp)) {
                        MarkdownDocumentViewer(
                            text = value.text,
                            onCopyCode = { code ->
                                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                                    ?.setPrimaryClip(ClipData.newPlainText("Code", code))
                                model.notice("Copied to clipboard")
                            },
                            onOpenTarget = { target ->
                                val baseDir = document.relativePath.substringBeforeLast('/', "").ifBlank { null }
                                model.openChatTarget(target, origin, beside = true, baseDir = baseDir)
                            },
                            resolveImageFile = { rel ->
                                val parentDir = document.file?.parentFile
                                if (parentDir != null) java.io.File(parentDir, rel.removePrefix("./")).takeIf { it.isFile }
                                else null
                            },
                        )
                    }
                    PreviewFormat.CsvTable -> {
                        val delim = if (document.relativePath.endsWith(".tsv", ignoreCase = true)) '\t' else ','
                        val sheet = remember(value.text, delim) { parseDelimitedTable(value.text, delim) }
                        Box(Modifier.fillMaxSize().padding(10.dp)) { SpreadsheetDocumentViewer(listOf(sheet)) }
                    }
                    PreviewFormat.Svg, PreviewFormat.Html -> Box(Modifier.fillMaxSize().padding(10.dp)) {
                        SvgOrHtmlPreviewView(backingFile, value.text)
                    }
                    else -> CodeEditor(value, ::change, document.relativePath, document.savedText, wrapLines)
                }
                else -> CodeEditor(value, ::change, document.relativePath, document.savedText, wrapLines)
            }
        }
        if (keyboard && !document.isBinary && (!canTogglePreview || !previewTab)) {
            KeyBar(
                tool = OrionKeyTool.Editor,
                windowTitle = nav?.title ?: name,
                onSwitchWindow = { nav?.overview?.invoke() },
                onHide = { hideKeyboard(view) },
                returnTitle = nav?.returnTitle,
                onReturn = { nav?.onReturn?.invoke() },
                onKey = { stroke ->
                    when (stroke.key) {
                        "Undo" -> undo()
                        "ArrowLeft" -> value = value.copy(selection = TextRange((value.selection.min - 1).coerceAtLeast(0)))
                        "ArrowRight" -> value = value.copy(selection = TextRange((value.selection.max + 1).coerceAtMost(value.text.length)))
                        else -> change(value.insert(if (stroke.key == "Tab") "    " else stroke.key))
                    }
                },
                windowIcon = { Icon(OrionIcons.Editor, null, Modifier.size(16.dp), tint = OrionColors.label) },
            )
        } else if (!document.isBinary) {
            val line = value.text.take(value.selection.start).count { it == '\n' } + 1
            val column = value.selection.start - (value.text.lastIndexOf('\n', value.selection.start - 1) + 1) + 1
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${document.format.label} · Ln $line, Col $column · ${value.text.count { it == '\n' } + 1} lines",
                    Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.sp))
                if (redoHistory.isNotEmpty()) Text("Redo ready", style = OrionType.secondary.copy(fontSize = 11.5.sp, color = OrionColors.accentText),
                    modifier = Modifier.clickable { redo() }.padding(horizontal = 6.dp))
            }
        } else {
            document.file?.let { backing ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("${document.format.label} · ${formatByteSize(backing.length())}",
                        Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.sp))
                    Text("Open externally", style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.accentText),
                        modifier = Modifier.clickable { model.openExternal(backing) }.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
    }
    discardTab?.let { doc ->
        OrionAlert("Discard unsaved edits in ${doc.relativePath.substringAfterLast('/')}?", { discardTab = null }, listOf(
            AlertAction("Keep editing", {}, primary = true),
            AlertAction("Discard", { model.closeEditorTab(doc.relativePath, origin) }, destructive = true),
        ))
    }
}

private fun TextFieldValue.insert(text: String): TextFieldValue {
    val start = selection.min
    val next = this.text.replaceRange(start, selection.max, text)
    return TextFieldValue(next, TextRange(start + text.length))
}

private val EditorKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
)

@Composable
private fun CodeEditor(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    path: String,
    savedText: String,
    wrapLines: Boolean,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val highlight = remember(path) { SyntaxHighlight(path.substringAfterLast('.', "").lowercase()) }
    val style = OrionType.code.copy(fontSize = 13.5.sp, lineHeight = 21.sp, color = OrionColors.label)
    val density = LocalDensity.current
    val text = value.text
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    val gutter = (lines.toString().length * 9 + 18).dp
    val savedLines = remember(savedText) { savedText.lines() }
    val currentLines = remember(text) { text.lines() }
    val horizontalMod = if (wrapLines) Modifier else Modifier.horizontalScroll(rememberScrollState())

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val paneHeight = maxHeight
        Row(
            Modifier.fillMaxSize().verticalScroll(windowScrollState("editor:$path")).then(horizontalMod)
                .padding(start = 4.dp, top = 12.dp, bottom = 12.dp),
        ) {
            val result = layout
            if (result != null && lines <= 5000 && result.layoutInput.text.length == text.length) {
                Column(Modifier.width(gutter)) {
                    var start = 0
                    for (i in 1..lines) {
                        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
                        val first = result.getLineForOffset(start)
                        val last = result.getLineForOffset(end)
                        val height = with(density) { (result.getLineBottom(last) - result.getLineTop(first)).toDp() }
                        val current = value.selection.start in start..end
                        val lineModified = currentLines.getOrNull(i - 1) != savedLines.getOrNull(i - 1)
                        Row(
                            Modifier.fillMaxWidth().height(height).padding(end = 6.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.End,
                        ) {
                            if (lineModified) {
                                Box(Modifier.width(2.5.dp).height(18.dp).background(OrionColors.finished, CircleShape))
                                Spacer(Modifier.width(4.dp))
                            }
                            Text("$i", style = style.copy(color = if (current) OrionColors.label else OrionColors.secondaryLabel.copy(alpha = .45f)))
                        }
                        start = end + 1
                    }
                }
            } else Spacer(Modifier.width(gutter))
            BasicTextField(
                value,
                onChange,
                Modifier.weight(1f, fill = wrapLines).widthIn(min = 240.dp).heightIn(min = (paneHeight - 24.dp).coerceAtLeast(0.dp)).padding(end = 12.dp),
                textStyle = style,
                cursorBrush = SolidColor(OrionColors.accent),
                keyboardOptions = EditorKeyboard,
                visualTransformation = highlight,
                onTextLayout = { layout = it },
            )
        }
    }
}

private class SyntaxHighlight(private val ext: String) : VisualTransformation {
    private val plain = ext in setOf("", "txt", "md", "log", "csv")
    private val hashComments = ext in setOf("py", "sh", "bash", "yml", "yaml", "toml", "rb", "conf", "cfg", "mk", "dockerfile")
    private val pattern = Regex(
        (if (hashComments) "(#[^\\n]*)" else "(//[^\\n]*|/\\*[\\s\\S]*?\\*/)") +
            "|(\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')" +
            "|(@[A-Za-z_]\\w*)|(\\b\\d+(?:\\.\\d+)?\\b)|([A-Za-z_]\\w*)")

    override fun filter(text: AnnotatedString): TransformedText {
        if (plain || text.length > 120_000) return TransformedText(text, OffsetMapping.Identity)
        val source = text.text
        val styled = buildAnnotatedString {
            append(source)
            for (match in pattern.findAll(source)) {
                val range = match.range
                val color = when {
                    match.groups[1] != null -> OrionColors.comment
                    match.groups[2] != null -> OrionColors.string
                    match.groups[3] != null -> OrionColors.decorator
                    match.groups[4] != null -> OrionColors.decorator
                    else -> {
                        val word = match.value
                        when {
                            word in keywords -> OrionColors.keyword
                            word.first().isUpperCase() -> OrionColors.type
                            source.getOrNull(range.last + 1) == '(' -> OrionColors.function
                            else -> null
                        }
                    }
                } ?: continue
                addStyle(SpanStyle(color = color), range.first, range.last + 1)
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is SyntaxHighlight && other.ext == ext
    override fun hashCode() = ext.hashCode()

    private companion object {
        val keywords = setOf(
            "abstract", "and", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data",
            "def", "default", "del", "do", "elif", "else", "enum", "except", "export", "extends", "false", "False", "final",
            "finally", "fn", "for", "from", "fun", "func", "function", "if", "impl", "implements", "import", "in", "interface",
            "internal", "is", "lambda", "let", "match", "mut", "new", "None", "not", "null", "object", "or", "override",
            "package", "pass", "private", "protected", "pub", "public", "raise", "return", "self", "static", "struct",
            "super", "switch", "this", "throw", "true", "True", "try", "type", "typedef", "use", "val", "var", "void",
            "when", "while", "with", "yield", "int", "char", "float", "double", "long", "bool", "boolean", "string", "include",
            "then", "fi", "esac", "done", "echo", "local", "sizeof", "unsigned", "#include", "struct", "go", "defer",
        )
    }
}
