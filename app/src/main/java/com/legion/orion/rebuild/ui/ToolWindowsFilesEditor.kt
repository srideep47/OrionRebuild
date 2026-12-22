package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Files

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
    val splitFrame = LocalProjectFrame.current
    val view = LocalView.current
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var filterMode by rememberSaveable { mutableStateOf("files") } // "files", "changed", "trash"
    var sortMode by rememberSaveable { mutableStateOf("name") } // "name", "kind", "date", "size"
    var gridView by rememberSaveable { mutableStateOf(false) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var addMenu by remember { mutableStateOf(false) }
    var pathMenu by remember { mutableStateOf(false) }
    var doctorOpen by remember { mutableStateOf(false) }
    var openHereSheet by remember { mutableStateOf(false) }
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
    val parts = remember(state.directory) { state.directory.split('/').filter(String::isNotEmpty) }
    val openRoot = {
        filterMode = "files"
        model.openEntry(WorkspaceEntry(projectName, true, ""), origin = origin)
    }
    val navigateUp = {
        val parentRel = parts.dropLast(1).joinToString("/")
        model.openEntry(WorkspaceEntry(parts.dropLast(1).lastOrNull() ?: projectName, true, parentRel), origin = origin)
    }

    val searchActive = searchOpen || query.isNotEmpty()
    val closeSearch = {
        query = ""
        searchOpen = false
        hideKeyboard(view)
    }

    BackHandler(enabled = LocalWindowActive.current && searchActive) {
        closeSearch()
    }
    BackHandler(enabled = LocalWindowActive.current && !searchActive && !selectMode && (filterMode != "files" || parts.isNotEmpty())) {
        if (filterMode != "files") filterMode = "files" else navigateUp()
    }
    BackHandler(enabled = LocalWindowActive.current && !searchActive && selectMode) {
        selectMode = false
        selectedPaths = emptySet()
    }

    val baseEntries = remember(filterMode, git.files, state.entries) {
        if (filterMode == "changed") {
            git.files.map {
                WorkspaceEntry(it.path.trimEnd('/').substringAfterLast('/'), it.path.endsWith("/"), it.path.trimEnd('/'))
            }
        } else state.entries
    }
    val needle = query.trim()
    val shown = remember(baseEntries, needle, sortMode) {
        val filtered = if (needle.isEmpty()) baseEntries else baseEntries.filter { it.name.contains(needle, ignoreCase = true) }
        val comp = when (sortMode) {
            "kind" -> compareBy<WorkspaceEntry> { !it.isDirectory }
                .thenBy { it.name.substringAfterLast('.', "").lowercase() }
                .thenBy { it.name.lowercase() }
            "date" -> compareBy<WorkspaceEntry> { !it.isDirectory }
                .thenByDescending { it.lastModifiedMs }
                .thenBy { it.name.lowercase() }
            "size" -> compareBy<WorkspaceEntry> { !it.isDirectory }
                .thenByDescending { if (it.isDirectory) it.childCount.toLong() else it.sizeBytes }
                .thenBy { it.name.lowercase() }
            else -> compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy { it.name.lowercase() }
        }
        filtered.sortedWith(comp)
    }
    val selectedEntries = remember(state.entries, selectedPaths) { state.entries.filter { it.relativePath in selectedPaths } }

    val launch = LocalLaunch.current
    val currentTitle = when (filterMode) {
        "changed" -> "Changed"
        "trash" -> "Trash"
        else -> parts.lastOrNull() ?: projectName
    }
    val itemCount = "${shown.size} item${if (shown.size == 1) "" else "s"}"
    val statusSubtitle = when (filterMode) {
        "changed" -> "$projectName · $itemCount"
        "trash" -> "${trashItems.size} item${if (trashItems.size == 1) "" else "s"}"
        else -> if (parts.isEmpty()) itemCount else (listOf(projectName) + parts.dropLast(1)).joinToString(" / ")
    }
    val stopSelecting = { selectMode = false; selectedPaths = emptySet() }

    Column(Modifier.fillMaxSize()) {
        if (searchActive) Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OrionField(query, { query = it }, "Search $currentTitle", Modifier.weight(1f), focus = true, fill = OrionColors.surface2,
                leading = { Icon(OrionIcons.Search, null, Modifier.size(16.dp), tint = OrionColors.secondaryLabel) })
            PillButton("Cancel", closeSearch, style = PillStyle.Plain)
        } else if (selectMode) {
            val allSelected = shown.isNotEmpty() && selectedPaths.size >= shown.size
            ToolHeader(if (selectedPaths.isEmpty()) "Select items" else "${selectedPaths.size} selected") {
                PillButton(if (allSelected) "None" else "All", {
                    selectedPaths = if (allSelected) emptySet() else shown.mapTo(mutableSetOf()) { it.relativePath }
                }, style = PillStyle.Plain)
                PillButton("Done", stopSelecting)
            }
        } else ToolHeader(currentTitle, statusSubtitle,
            back = when {
                filterMode != "files" -> ({ filterMode = "files" })
                parts.isNotEmpty() -> navigateUp
                else -> null
            },
            backLabel = "Back to ${if (filterMode != "files") "files" else parts.dropLast(1).lastOrNull() ?: projectName}",
            onTitle = if (filterMode == "files" && parts.isNotEmpty()) ({ pathMenu = true }) else null,
            menuLabel = "View and folder options",
            menu = { buildList {
                add(OrionMenuAction("Select items", { selectMode = true; selectedPaths = emptySet() }, OrionIcons.SelectFiles))
                if (launch != null) add(OrionMenuAction("Open this folder in…", { openHereSheet = true }, OrionIcons.OpenWindow))
                add(OrionMenuAction("Changed files", { filterMode = "changed" }, OrionIcons.Git))
                add(OrionMenuAction("Trash", { filterMode = "trash" }, OrionIcons.Delete, dividerAfter = true))
                add(OrionMenuAction(if (gridView) "Show as list" else "Show as grid", { gridView = !gridView }, if (gridView) OrionIcons.Files else OrionIcons.Overview))
                for ((id, label) in listOf("name" to "Sort by name", "kind" to "Sort by kind", "date" to "Sort by date", "size" to "Sort by size"))
                    add(OrionMenuAction(label, { sortMode = id }, checked = sortMode == id, dividerAfter = id == "size"))
                add(OrionMenuAction("Refresh", { model.refreshFiles(origin = origin); model.refreshGit(origin = origin) }, OrionIcons.Reload))
                add(OrionMenuAction("Check developer tools", { doctorOpen = true }, OrionIcons.Activity))
                if (launch != null) add(OrionMenuAction("Projects and backups", { launch(WindowType.Projects, null, null, false) }, OrionIcons.Archive))
            } }) {
            // Jump straight to any folder above this one.
            if (pathMenu) OrionContextMenu(
                listOf(OrionMenuAction(projectName, openRoot, OrionIcons.Files)) + parts.dropLast(1).mapIndexed { idx, segment ->
                    OrionMenuAction(segment, {
                        model.openEntry(WorkspaceEntry(segment, true, parts.take(idx + 1).joinToString("/")), origin = origin)
                    }, OrionIcons.Folder)
                }, { pathMenu = false })
            ShellIcon(OrionIcons.Search, "Search $currentTitle", { searchOpen = true }, fill = Color.Transparent, size = 18.dp)
            if (filterMode == "files") Box {
                ShellIcon(OrionIcons.Add, "Create or import", { addMenu = true }, fill = Color.Transparent, size = 19.dp)
                if (addMenu) OrionContextMenu(listOf(
                    OrionMenuAction("New file", { create = "New file" }, OrionIcons.Editor),
                    OrionMenuAction("New folder", { create = "New folder" }, OrionIcons.Folder, dividerAfter = true),
                    OrionMenuAction("Import files", { importFiles.launch(arrayOf("*/*")) }, OrionIcons.Download),
                    OrionMenuAction("Import a folder", { importFolder.launch(null) }, OrionIcons.Files),
                ), { addMenu = false })
            }
        }

        // Git work is mentioned only when there is some.
        if (filterMode == "files" && !selectMode && !searchActive && git.files.isNotEmpty())
            Row(Modifier.fillMaxWidth().height(40.dp).clickable(role = Role.Button) { filterMode = "changed" }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (git.files.size == 1) "1 changed file" else "${git.files.size} changed files", Modifier.weight(1f),
                    style = OrionType.secondary.copy(fontSize = 13.5.sp, color = OrionColors.accentText))
                Icon(OrionIcons.ChevronRight, null, Modifier.size(12.dp), tint = OrionColors.accentText)
            }

        if (filterMode == "trash") {
            val filteredTrash = remember(trashItems, needle) {
                if (needle.isEmpty()) trashItems
                else trashItems.filter { it.substringAfter('_', it).contains(needle, ignoreCase = true) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize()) {
                    if (filteredTrash.isEmpty()) {
                        item { EmptyFilesNote(needle, isTrash = true, changedOnly = false) }
                    }
                    itemsIndexed(filteredTrash, key = { _, t -> t }) { i, name ->
                        val display = name.substringAfter('_', name)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(OrionColors.surface2),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(OrionIcons.Delete, null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(display, style = OrionType.body.copy(fontSize = 15.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Deleted item", style = OrionType.secondary.copy(fontSize = 12.sp))
                            }
                            PillButton("Restore", {
                                model.restoreTrash(name, origin)
                                trashItems = trashItems.filterNot { it == name }
                            }, style = PillStyle.Tinted)
                        }
                        if (i < filteredTrash.lastIndex) OrionDivider(Modifier.padding(start = 62.dp))
                    }
                }
            }
        } else {
            val onTapEntry: (WorkspaceEntry) -> Unit = { entry ->
                if (selectMode) {
                    selectedPaths = if (entry.relativePath in selectedPaths) selectedPaths - entry.relativePath
                    else selectedPaths + entry.relativePath
                } else {
                    model.openEntry(entry, origin = origin)
                }
            }
            val entryMenuActions: (WorkspaceEntry) -> List<OrionMenuAction> = { entry ->
                val isZip = !entry.isDirectory && entry.name.endsWith(".zip", ignoreCase = true)
                buildList {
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
                    add(OrionMenuAction("Compress to .zip", { model.compressEntries(listOf(entry), origin) }, OrionIcons.Archive, dividerAfter = true))
                    add(OrionMenuAction("Copy to…", { transferAction = "copy" to listOf(entry) }, OrionIcons.Copy))
                    add(OrionMenuAction("Move to…", { transferAction = "move" to listOf(entry) }, OrionIcons.MoveFiles))
                    add(OrionMenuAction("Rename", { rename = entry }, OrionIcons.Rename, dividerAfter = true))
                    add(OrionMenuAction("Move to Trash", { deleteConfirm = listOf(entry) }, OrionIcons.Delete, destructive = true))
                }
            }

            if (gridView) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (shown.isEmpty()) {
                        EmptyFilesNote(needle, isTrash = false, changedOnly = filterMode == "changed")
                    } else {
                        LazyVerticalGrid(
                            GridCells.Adaptive(104.dp),
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(shown, key = { it.relativePath }) { entry ->
                                val picked = entry.relativePath in selectedPaths
                                Box {
                                    Column(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                            .background(if (picked) OrionColors.accentTint else OrionColors.surface2.copy(alpha = 0.72f))
                                            .border(
                                                width = if (picked) 1.dp else .5.dp,
                                                color = if (picked) OrionColors.accent else Color.White.copy(alpha = 0.08f),
                                                shape = RoundedCornerShape(14.dp),
                                            )
                                            .combinedClickable(onClick = { onTapEntry(entry) }, onLongClick = { actionsFor = entry.relativePath })
                                            .padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                            EntryBadgeIcon(entry, size = 40.dp)
                                            if (selectMode) {
                                                Box(
                                                    Modifier.align(Alignment.TopEnd).size(18.dp).clip(CircleShape)
                                                        .background(if (picked) OrionColors.accent else OrionColors.surface4)
                                                        .border(1.dp, OrionColors.surface1, CircleShape),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    if (picked) Icon(OrionIcons.Check, null, Modifier.size(11.dp), tint = OrionColors.onAccent)
                                                }
                                            }
                                        }
                                        Text(
                                            entry.name,
                                            style = OrionType.body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                                            color = OrionColors.label,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                        Text(
                                            entryMetadata(entry),
                                            style = OrionType.secondary.copy(fontSize = 11.sp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (actionsFor == entry.relativePath) {
                                        OrionContextMenu(entryMenuActions(entry), { actionsFor = null })
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = windowListState("files:" + state.directory, ready = state.entries.isNotEmpty()),
                    ) {
                        if (shown.isEmpty()) item { EmptyFilesNote(needle, isTrash = false, changedOnly = filterMode == "changed") }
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
                                        OrionContextMenu(entryMenuActions(entry), { actionsFor = null })
                                    }
                                }
                                if (i < shown.lastIndex) OrionDivider(Modifier.padding(start = 62.dp))
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = selectMode && selectedEntries.isNotEmpty(),
            enter = expandVertically(OrionMotion.enter(180)) + fadeIn(OrionMotion.enter(140)),
            exit = shrinkVertically(OrionMotion.exit(150)) + fadeOut(OrionMotion.exit(120)),
        ) {
            Row(Modifier.fillMaxWidth().background(OrionColors.surface1).padding(horizontal = 6.dp, vertical = 6.dp)) {
                SelectionAction(OrionIcons.Copy, "Copy", Modifier.weight(1f)) { transferAction = "copy" to selectedEntries }
                SelectionAction(OrionIcons.MoveFiles, "Move", Modifier.weight(1f)) { transferAction = "move" to selectedEntries }
                SelectionAction(OrionIcons.Archive, "Zip", Modifier.weight(1f)) { model.compressEntries(selectedEntries, origin); stopSelecting() }
                selectedEntries.singleOrNull()?.takeIf { !it.isDirectory }?.let { file ->
                    SelectionAction(OrionIcons.Share, "Export", Modifier.weight(1f)) {
                        pendingExportPath = file.relativePath
                        exportFile.launch(file.name)
                    }
                }
                SelectionAction(OrionIcons.Delete, "Trash", Modifier.weight(1f), OrionColors.failedText) { deleteConfirm = selectedEntries }
            }
        }
    }

    if (doctorOpen) {
        ProjectDoctorSheet(projects.find { it.id == projectId }, state.directory, model) { doctorOpen = false }
    }
    if (openHereSheet && launch != null) {
        OrionSheet("Open folder in…", { openHereSheet = false }, subtitle = currentTitle) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeader("Developer Tools")
                ListCard(color = OrionColors.surface2) {
                    OrionRow(
                        "Terminal",
                        divider = true,
                        disclosure = true,
                        leading = {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(OrionColors.surface2), contentAlignment = Alignment.Center) {
                                Icon(OrionIcons.Terminal, null, Modifier.size(18.dp), tint = Color(0xFF30D158))
                            }
                        },
                        onClick = {
                            openHereSheet = false
                            model.folderAt(projectId, state.directory)?.let { launch(WindowType.Terminal, it.id, null, false) }
                        },
                    )
                    OrionRow(
                        "Editor",
                        divider = true,
                        disclosure = true,
                        leading = {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF5E5CE6)), contentAlignment = Alignment.Center) {
                                Icon(OrionIcons.Editor, null, Modifier.size(18.dp), tint = Color.White)
                            }
                        },
                        onClick = {
                            openHereSheet = false
                            model.folderAt(projectId, state.directory)?.let { launch(WindowType.Editor, it.id, null, false) }
                        },
                    )
                    OrionRow(
                        "New Files Window",
                        disclosure = true,
                        leading = {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                                Image(painterResource(R.drawable.os_home_files), null, Modifier.size(24.dp))
                            }
                        },
                        onClick = {
                            openHereSheet = false
                            model.folderAt(projectId, state.directory)?.let { launch(WindowType.Files, it.id, null, false) }
                        },
                    )
                }
                SectionHeader("AI Coding Agents")
                ListCard(color = OrionColors.surface2) {
                    Agent.entries.forEachIndexed { idx, agent ->
                        OrionRow(
                            agent.label.removeSuffix(" CLI"),
                            divider = idx < Agent.entries.lastIndex,
                            disclosure = true,
                            leading = { ChatAgentBadge(agent, 32.dp) },
                            onClick = {
                                openHereSheet = false
                                model.folderAt(projectId, state.directory)?.let { launch(WindowType.Agent, it.id, agent.name, false) }
                            },
                        )
                    }
                }
            }
        }
    }

    create?.let { title ->
        TextPrompt(title, "Name", "Create", { create = null }, code = true) {
            create = null
            model.newEntry(it, title == "New folder", origin = origin)
        }
    }
    rename?.let { entry ->
        TextPrompt("Rename ${entry.name}", "New name", "Rename", { rename = null }, code = true, initial = entry.name) {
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
        ), message = "You can restore them later from Trash in the Files menu.")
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
                        OrionRow(
                            if (dest.isEmpty()) "$projectName root (~)" else "~/$dest",
                            divider = idx < destinations.lastIndex,
                            disclosure = true,
                            leading = { Icon(OrionIcons.Folder, null, Modifier.size(20.dp), tint = OrionColors.accentText) },
                            onClick = {
                                transferAction = null
                                if (mode == "copy") model.copyEntries(list, dest, origin)
                                else model.moveEntries(list, dest, origin)
                                selectMode = false
                                selectedPaths = emptySet()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, ink: Color = OrionColors.label, onClick: () -> Unit) {
    Column(modifier.height(52.dp).clip(OrionShapes.control).clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Icon(icon, null, Modifier.size(19.dp), tint = ink)
        Text(label, style = OrionType.secondary.copy(fontSize = 12.sp, color = ink), maxLines = 1)
    }
}

@Composable
private fun EntryBadgeIcon(entry: WorkspaceEntry, size: androidx.compose.ui.unit.Dp = 36.dp) {
    if (entry.isDirectory) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * .25f)).background(OrionColors.accentTint),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OrionIcons.Folder, null, Modifier.size(size * .60f), tint = OrionColors.accentText)
        }
    } else {
        val (label, color) = fileBadge(entry.name)
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * .25f))
                .background(color.copy(alpha = 0.15f))
                .border(.5.dp, color.copy(alpha = 0.28f), RoundedCornerShape(size * .25f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = OrionType.code.copy(fontSize = (size.value * .28f).sp, fontWeight = FontWeight.Bold), color = color, maxLines = 1)
        }
    }
}

private fun entryMetadata(entry: WorkspaceEntry): String {
    if (entry.isDirectory) {
        return when {
            entry.childCount < 0 -> "Folder"
            entry.childCount == 0 -> "Empty folder"
            entry.childCount == 1 -> "1 item"
            else -> "${entry.childCount} items"
        }
    }
    val sizeText = if (entry.sizeBytes > 0L) formatByteSize(entry.sizeBytes) else "0 B"
    if (entry.lastModifiedMs <= 0L) return sizeText
    val diffSec = ((System.currentTimeMillis() - entry.lastModifiedMs) / 1000L).coerceAtLeast(0L)
    val ageText = when {
        diffSec < 60L -> "just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86400L}d ago"
    }
    return "$sizeText · $ageText"
}

@Composable
private fun EmptyFilesNote(needle: String, isTrash: Boolean = false, changedOnly: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            when {
                isTrash -> OrionIcons.Delete
                changedOnly -> OrionIcons.Git
                else -> OrionIcons.Folder
            },
            null,
            Modifier.size(28.dp),
            tint = OrionColors.secondaryLabel.copy(alpha = 0.65f),
        )
        Text(
            when {
                needle.isNotEmpty() -> "No matches for “$needle”"
                isTrash -> "Trash is empty"
                changedOnly -> "Working tree clean"
                else -> "This folder is empty"
            },
            style = OrionType.rowTitle.copy(fontSize = 15.5.sp),
            color = OrionColors.label,
        )
        Text(
            when {
                needle.isNotEmpty() -> "Try a shorter search term or switch scope."
                isTrash -> "Deleted files appear here for easy recovery."
                changedOnly -> "Edits made by you or your AI agents appear here."
                else -> "Tap + to create a file, folder, or import from your phone."
            },
            style = OrionType.secondary.copy(fontSize = 13.sp),
            textAlign = TextAlign.Center,
        )
    }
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
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (selected) OrionColors.accentTint else Color.Transparent)
            .combinedClickable(role = Role.Button, onClick = open, onLongClickLabel = "File actions", onLongClick = actions)
            .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selectMode) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .then(if (selected) Modifier.background(OrionColors.accent) else Modifier.border(1.5.dp, OrionColors.surface4, CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(OrionIcons.Check, null, Modifier.size(13.dp), tint = OrionColors.onAccent)
            }
        }
        EntryBadgeIcon(entry, size = 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (showPath) entry.relativePath else entry.name,
                style = if (entry.isDirectory) OrionType.rowTitle.copy(fontSize = 15.5.sp) else OrionType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                color = OrionColors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                entryMetadata(entry),
                style = OrionType.secondary.copy(fontSize = 12.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (entry.isDirectory) {
            val inside = changes.keys.count { it.startsWith(entry.relativePath + "/") }
            if (inside > 0) {
                Box(
                    Modifier.clip(CircleShape).background(OrionColors.needsYou.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text("$inside", style = OrionType.code.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = OrionColors.needsYouText))
                }
            }
        } else {
            changes[entry.relativePath]?.let { change ->
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(letterColor(change.letter).copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(change.letter, style = OrionType.code.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), color = letterColor(change.letter))
                }
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = actions)
                .semantics { contentDescription = "Actions for ${entry.name}" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(OrionIcons.More, null, Modifier.size(15.dp), tint = OrionColors.secondaryLabel)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Count the same non-overlapping matches Replace All will change, without allocating
// a list of every possible substring in the document on each keystroke.
internal fun replacementCount(text: String, query: String): Int {
    if (query.isEmpty()) return 0
    var offset = 0
    var matches = 0
    while (offset <= text.length - query.length) {
        val next = text.indexOf(query, offset)
        if (next < 0) break
        matches++
        offset = next + query.length
    }
    return matches
}

@OptIn(ExperimentalLayoutApi::class)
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
    val canTogglePreview = document != null && !document.isBinary && document.format in setOf(
        PreviewFormat.Markdown, PreviewFormat.CsvTable, PreviewFormat.Svg, PreviewFormat.Html,
    )
    val demoRevision = origin?.ui?.get(DEMO_SOURCE)?.takeIf { document?.relativePath == "index.html" }
    var previewTab by rememberSaveable(document?.relativePath, demoRevision) {
        mutableStateOf(
            demoRevision == null && document != null && (document.isBinary || document.format in setOf(
                PreviewFormat.Markdown, PreviewFormat.CsvTable, PreviewFormat.Svg, PreviewFormat.Html,
            ))
        )
    }

    if (document == null) {
        val actions = LocalProjectActions.current
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface2),
                contentAlignment = Alignment.Center) {
                Icon(OrionIcons.Editor, null, Modifier.size(30.dp), tint = OrionColors.agentChangeText)
            }
            Spacer(Modifier.height(14.dp))
            Text("Choose a file", style = OrionType.sheetTitle)
            Spacer(Modifier.height(6.dp))
            Text("Open a file here or browse alongside the editor.",
                style = OrionType.secondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                PillButton("Open Files", { launch?.invoke(WindowType.Files, origin?.projectId ?: DRIVE_ID, null, false) },
                    style = PillStyle.Primary, enabled = launch != null)
                if (actions != null) PillButton("Open beside Files", {
                    actions.openBeside(WindowType.Files)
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

    val history = remember(document.relativePath) { EditorHistory() }
    var value by remember(document.relativePath) { mutableStateOf(TextFieldValue(document.text)) }
    LaunchedEffect(document.relativePath, document.text) {
        // A queued model echo can trail keyboard input. Never move the cursor back
        // to that older edit while the current session holds a newer document.
        val latest = origin?.let { model.state.value.sessions[it.id]?.document }
        if (latest != null && (latest.relativePath != document.relativePath || latest.text != document.text))
            return@LaunchedEffect
        if (value.text != document.text) {
            history.clear()
            val end = minOf(value.selection.end, document.text.length)
            value = TextFieldValue(document.text, TextRange(end))
        }
    }
    fun change(next: TextFieldValue) {
        val previous = value
        value = next
        if (next.text != previous.text) {
            history.add(previous, next)
            model.edit(next.text, document.bufferId, origin = origin)
        }
    }
    fun restore(next: TextFieldValue?) {
        if (next == null) return
        value = next
        model.edit(next.text, document.bufferId, origin = origin)
    }
    fun undo() = restore(history.undo(value))
    fun redo() = restore(history.redo(value))

    val keyboard = rememberKeyboardVisible()
    val name = document.relativePath.substringAfterLast('/')
    val folderLabel = listOf(projectName, document.relativePath.substringBeforeLast('/', ""))
        .filter(String::isNotBlank).joinToString(" / ")
    Column(Modifier.fillMaxSize()) {
        val editing = !document.isBinary && document.recovery == null && (!canTogglePreview || !previewTab)
        ToolHeader(name, folderLabel, menuLabel = "Editor actions", menu = { buildList {
            if (editing) {
                add(OrionMenuAction("Find and replace", { findOpen = !findOpen }, OrionIcons.Find))
                add(OrionMenuAction("Undo", { undo() }, OrionIcons.Return))
                add(OrionMenuAction("Redo", { redo() }, OrionIcons.Redo))
                add(OrionMenuAction("Wrap long lines", { wrapLines = !wrapLines }, checked = wrapLines, dividerAfter = true))
            }
            if (document.recovery == null) add(OrionMenuAction("Ask an agent about this", {
                val curLine = value.text.take(value.selection.start).count { it == '\n' } + 1
                val suffix = if (document.isBinary) "." else " around line $curLine."
                model.handoffToAgent("Please review `${document.relativePath}`$suffix", origin)
            }, OrionIcons.AgentTools))
            add(OrionMenuAction("Show Git changes", { launch?.invoke(WindowType.Git, origin?.projectId ?: DRIVE_ID, null, false) }, OrionIcons.Git))
            add(OrionMenuAction("Open Files", { launch?.invoke(WindowType.Files, origin?.projectId ?: DRIVE_ID, null, false) }, OrionIcons.Files, dividerAfter = true))
            document.file?.let { backing ->
                add(OrionMenuAction("Open in an Android app", { model.openExternal(backing) }, OrionIcons.OpenWindow))
                add(OrionMenuAction("Share", { model.shareWorkspaceFile(backing) }, OrionIcons.Share, dividerAfter = true))
            }
            add(OrionMenuAction("Close file", { closeTab(document) }, OrionIcons.Xmark))
        } }) {
            if (canTogglePreview && document.recovery == null) PillButton(if (previewTab) "Edit" else "Preview", { previewTab = !previewTab }, style = PillStyle.Plain)
            if (document.isDirty && !document.isBinary && document.recovery == null) PillButton("Save", { model.save(origin = origin) }, style = PillStyle.Primary)
        }
        // One file needs no tabs.
        if (tabs.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val active = tab.relativePath == document.relativePath
                Row(Modifier.height(38.dp).clip(OrionShapes.control).background(if (active) OrionColors.surface3 else Color.Transparent)
                    .clickable { model.selectEditorTab(tab.relativePath, origin) }.padding(start = 12.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tab.relativePath.substringAfterLast('/'), style = OrionType.body.copy(fontSize = 13.5.sp),
                        color = if (active) OrionColors.label else OrionColors.secondaryLabel, maxLines = 1)
                    if (tab.recovery != null) Text("Recover", style = OrionType.secondary.copy(color = OrionColors.accentText))
                    else if (tab.isDirty) Box(Modifier.size(7.dp).background(OrionColors.accentText, CircleShape))
                    Box(Modifier.size(34.dp).clip(CircleShape).clickable { closeTab(tab) }, contentAlignment = Alignment.Center) {
                        Icon(OrionIcons.Xmark, "Close ${tab.relativePath}", Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
                    }
                }
            }
        }

        if (document.recovery != null) {
            key(document.relativePath) {
                EditorRecoveryPanel(document,
                    retry = { model.retryRecovery(origin, document) },
                    restore = { model.resolveRecovery(origin, document, restore = true) },
                    saveCopy = { model.saveRecoveryCopy(origin, document) },
                    discard = { model.resolveRecovery(origin, document, restore = false) })
            }
            return@Column
        }
        if (findOpen && !document.isBinary) {
            val matchCount = remember(findQuery, value.text) {
                replacementCount(value.text, findQuery)
            }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                    .background(OrionColors.surface2).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OrionField(findQuery, { findQuery = it }, "Find", Modifier.weight(1f), mono = true, fill = OrionColors.surface1, keyboard = LiteralKeyboard)
                    Text("$matchCount", style = OrionType.secondary, modifier = Modifier.padding(horizontal = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OrionField(replaceQuery, { replaceQuery = it }, "Replace with", Modifier.weight(1f), mono = true, fill = OrionColors.surface1, keyboard = LiteralKeyboard)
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

        Box(Modifier.weight(1f).fillMaxWidth()) {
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
                        if (demoRevision != null) OfflinePage(value.text) else SvgOrHtmlPreviewView(backingFile, value.text)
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
                if (history.canRedo) Text("Redo ready", style = OrionType.secondary.copy(fontSize = 11.5.sp, color = OrionColors.accentText),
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
            AlertAction("Discard", { model.closeEditorTab(doc.relativePath, origin, confirmed = doc) }, destructive = true),
        ))
    }
}

private fun TextFieldValue.insert(text: String): TextFieldValue {
    val start = selection.min
    val next = this.text.replaceRange(start, selection.max, text)
    return TextFieldValue(next, TextRange(start + text.length))
}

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
    val savedLines = remember(savedText, lines <= 5000) { if (lines <= 5000) savedText.lines() else emptyList() }
    val currentLines = remember(text) { if (lines <= 5000) text.lines() else emptyList() }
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
                keyboardOptions = LiteralKeyboard,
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
