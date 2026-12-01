package com.legion.orion.rebuild.ui

import android.content.Context
import android.view.View
import android.view.inputmethod.InputMethodManager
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.terminal.TerminalSession

/** What a tool window needs from the shell: its name for the key bar and a way to open Overview. */
internal data class WindowNav(val title: String, val overview: () -> Unit)
internal val LocalWindowNav = staticCompositionLocalOf<WindowNav?> { null }

internal fun hideKeyboard(view: View) {
    view.context.getSystemService(Context.INPUT_METHOD_SERVICE).let { it as InputMethodManager }
        .hideSoftInputFromWindow(view.windowToken, 0)
    view.rootView.findFocus()?.clearFocus()
}

// ---------------------------------------------------------------------------------------------
// Shared pieces

/** The large title on the black window background used by every tool screen in the designs. */
@Composable
internal fun ToolTitle(
    title: String,
    subtitle: String? = null,
    monoSubtitle: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    // In a v3 project the header names the project and the tab names the tool: keep only the detail and actions.
    if (LocalProjectFrame.current) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(subtitle?.takeIf { it.isNotBlank() } ?: "", Modifier.weight(1f),
                style = if (monoSubtitle) OrionType.code.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel)
                    else OrionType.secondary.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailing()
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = OrionType.largeTitle.copy(fontSize = 30.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle,
                style = if (monoSubtitle) OrionType.code.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel)
                    else OrionType.secondary.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
internal fun ToolChip(label: String, onClick: () -> Unit, selected: Boolean = false, leading: (@Composable () -> Unit)? = null) {
    Row(Modifier.height(36.dp).clip(OrionShapes.pill).background(if (selected) OrionColors.label else OrionColors.surface2)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(start = if (leading != null) 6.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        leading?.invoke()
        Text(label, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = if (selected) Color.Black else OrionColors.label, maxLines = 1)
    }
}

/** A rounded surface1 card that fills the window width, as used for lists and panes in the designs. */
@Composable
private fun Pane(modifier: Modifier = Modifier, color: Color = OrionColors.surface1, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(color), content = content)
}

@Composable
private fun RowDivider(start: Int = 54) {
    Spacer(Modifier.fillMaxWidth().padding(start = start.dp).height(.5.dp).background(OrionColors.separator))
}

@Composable
private fun BigButton(label: String, onClick: () -> Unit, modifier: Modifier, primary: Boolean, enabled: Boolean = true) {
    Box(modifier.height(52.dp).clip(RoundedCornerShape(18.dp))
        .background(if (!enabled) OrionColors.surface2 else if (primary) OrionColors.accent else OrionColors.surface2)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, style = OrionType.rowTitle.copy(fontSize = 17.sp),
            color = if (enabled) OrionColors.label else OrionColors.secondaryLabel, maxLines = 1)
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit,
                        primary: Boolean, enabled: Boolean = true) {
    Box(Modifier.size(48.dp).clip(CircleShape)
        .background(if (!enabled) OrionColors.surface2 else if (primary) OrionColors.accent else OrionColors.surface3)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) OrionColors.label else OrionColors.secondaryLabel)
    }
}

@Composable
private fun IconTile(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(OrionColors.surface3),
        contentAlignment = Alignment.Center, content = content)
}

// ---------------------------------------------------------------------------------------------
// Git data

internal data class GitFile(val path: String, val index: Char, val work: Char) {
    val staged: Boolean get() = index != ' ' && index != '?'
    val conflicted: Boolean get() = index == 'U' || work == 'U' || (index == 'A' && work == 'A') || (index == 'D' && work == 'D')
    val letter: String get() = when {
        conflicted -> "!"
        index == '?' -> "U"
        index == 'A' || work == 'A' -> "A"
        index == 'D' || work == 'D' -> "D"
        index == 'R' -> "R"
        else -> "M"
    }
}

internal data class GitSummary(val branch: String, val upstream: String?, val ahead: Int, val behind: Int, val files: List<GitFile>)

/** Parses `git status --short --branch`. */
internal fun parseGitStatus(text: String): GitSummary {
    var branch = ""
    var upstream: String? = null
    var ahead = 0
    var behind = 0
    val files = mutableListOf<GitFile>()
    text.lineSequence().forEach { line ->
        if (line.startsWith("## ")) {
            val head = line.removePrefix("## ")
            val core = head.substringBefore(" [")
            branch = core.substringBefore("...").removePrefix("No commits yet on ").removePrefix("Initial commit on ")
            if ("..." in core) upstream = core.substringAfter("...")
            Regex("ahead (\\d+)").find(head)?.let { ahead = it.groupValues[1].toInt() }
            Regex("behind (\\d+)").find(head)?.let { behind = it.groupValues[1].toInt() }
        } else if (line.length > 3) {
            val path = line.substring(3).substringAfter(" -> ").trim('"')
            files += GitFile(path, line[0], line[1])
        }
    }
    return GitSummary(branch, upstream, ahead, behind, files)
}

/** Lines added and removed per path from `git diff --numstat`, unstaged and staged together. */
internal fun parseNumstat(text: String): Map<String, Pair<Int, Int>> {
    val totals = mutableMapOf<String, Pair<Int, Int>>()
    text.lineSequence().forEach { line ->
        val parts = line.split('\t')
        if (parts.size >= 3) {
            val (a, d) = (parts[0].toIntOrNull() ?: 0) to (parts[1].toIntOrNull() ?: 0)
            val path = parts.drop(2).joinToString("\t").substringAfter(" => ")
            val old = totals[path] ?: (0 to 0)
            totals[path] = (old.first + a) to (old.second + d)
        }
    }
    return totals
}

private fun letterColor(letter: String) = when (letter) {
    "A", "U" -> OrionColors.finished
    "D", "!" -> OrionColors.failed
    "R" -> OrionColors.accentText
    else -> OrionColors.needsYou
}

private fun fileBadge(name: String): Pair<String, Color> {
    val ext = name.substringAfterLast('.', "").lowercase()
    val color = when (ext) {
        "py", "js", "mjs", "cjs", "jsx" -> Color(0xFFFFD60A)
        "kt", "kts", "gradle", "swift" -> Color(0xFFBF5AF2)
        "java", "rs", "html", "xml" -> Color(0xFFFF9F0A)
        "ts", "tsx", "css", "scss" -> OrionColors.accentText
        "c", "h", "cpp", "cc", "hpp", "go" -> OrionColors.type
        "sh", "bash", "json", "yaml", "yml", "toml" -> OrionColors.finished
        else -> OrionColors.secondaryLabel
    }
    return ext.take(3).ifEmpty { "·" } to color
}

// ---------------------------------------------------------------------------------------------
// Files

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FilesWindow(state: ProjectState, model: WorkspaceViewModel, projects: List<Project>, projectId: String?) {
    val origin = LocalActionWindow.current
    if (state.document != null) {
        EditorWindow(state, model, projects.nameOf(projectId))
        return
    }
    val projectName = projects.nameOf(projectId)
    var query by rememberSaveable { mutableStateOf("") }
    var changedOnly by rememberSaveable { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var delete by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var actionsFor by remember { mutableStateOf<String?>(null) }
    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), { uris -> model.importFiles(uris, origin) })
    LaunchedEffect(Unit) { if (state.gitStatus.isBlank()) model.refreshGit(origin = origin) }
    val git = remember(state.gitStatus) { parseGitStatus(state.gitStatus) }
    val changes = remember(git) { git.files.associateBy { it.path.trimEnd('/') } }
    val openRoot = { changedOnly = false; model.openEntry(WorkspaceEntry(projectName, true, ""), origin = origin) }
    Column(Modifier.fillMaxSize()) {
        val launch = LocalLaunch.current
        var openHere by remember { mutableStateOf(false) }
        ToolTitle("Files", "~/" + listOfNotNull(projectId?.takeIf { it.startsWith("dir:") }?.removePrefix("dir:"),
            state.directory.ifEmpty { null }).joinToString("/")) {
            if (launch != null) Box {
                ShellIcon(OrionIcons.Terminal, "Open this folder in an app", { openHere = true }, fill = Color.Transparent)
                if (openHere) OrionContextMenu(buildList {
                    add(OrionMenuAction("Open in Terminal", {
                        openHere = false
                        model.folderAt(projectId, state.directory)?.let { launch(WindowType.Terminal, it.id, null, false) }
                    }, OrionIcons.Terminal, dividerAfter = true))
                    listOf(Agent.Claude, Agent.Codex, Agent.Antigravity, Agent.Gemini, Agent.Grok).forEach { agent ->
                        add(OrionMenuAction("Open with ${agent.label.removeSuffix(" CLI")}", {
                            openHere = false
                            model.folderAt(projectId, state.directory)?.let { launch(WindowType.Agent, it.id, agent.name, false) }
                        }, OrionIcons.AgentTools))
                    }
                }, { openHere = false })
            }
            ShellIcon(OrionIcons.Reload, "Refresh", { model.refreshFiles(origin = origin); model.refreshGit(origin = origin) }, fill = Color.Transparent)
            Box {
                ShellIcon(OrionIcons.Add, "New file or folder", { addMenu = true }, fill = Color.Transparent)
                if (addMenu) OrionContextMenu(listOf(
                    OrionMenuAction("New file", { create = "New file" }, OrionIcons.Editor),
                    OrionMenuAction("New folder", { create = "New folder" }, OrionIcons.Files),
                    OrionMenuAction("Import from phone", { importFiles.launch(arrayOf("*/*")) }, OrionIcons.Download),
                ), { addMenu = false })
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolChip(projectName, openRoot, selected = !changedOnly,
                leading = { ProjectMark(projects, projectId, TileSize.Overview) })
            ToolChip("Changed ${git.files.size}", { changedOnly = !changedOnly }, selected = changedOnly)
            ToolChip("Phone storage", { importFiles.launch(arrayOf("*/*")) })
        }
        if (!changedOnly) {
            val parts = state.directory.split('/').filter(String::isNotEmpty)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Crumb(projectName, parts.isEmpty(), openRoot)
                parts.forEachIndexed { i, part ->
                    Text("  /  ", style = OrionType.code.copy(color = OrionColors.secondaryLabel))
                    Crumb(part, i == parts.lastIndex) { model.openEntry(WorkspaceEntry(part, true, parts.take(i + 1).joinToString("/")), origin = origin) }
                }
            }
        } else Spacer(Modifier.height(8.dp))
        val rows = if (changedOnly) git.files.map { WorkspaceEntry(it.path.trimEnd('/').substringAfterLast('/'), it.path.endsWith("/"), it.path.trimEnd('/')) }
            else state.entries
        val needle = query.trim()
        val shown = rows.filter { needle.isEmpty() || it.name.contains(needle, ignoreCase = true) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(OrionColors.surface1),
            state = windowListState("files:" + state.directory, ready = state.entries.isNotEmpty())) {
            if (shown.isEmpty()) item {
                Text(when {
                    needle.isNotEmpty() -> "Nothing here matches “$needle”."
                    changedOnly -> "No changes. Edits you and your agents make appear here."
                    else -> "This folder is empty."
                }, Modifier.padding(18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
            }
            itemsIndexed(shown, key = { _, e -> e.relativePath }) { i, entry ->
                Box {
                    FileRow(entry, changes, showPath = changedOnly, open = { model.openEntry(entry, origin = origin) },
                        actions = { actionsFor = entry.relativePath })
                    if (actionsFor == entry.relativePath) OrionContextMenu(listOf(
                        OrionMenuAction("Open", { model.openEntry(entry, origin = origin) }, OrionIcons.OpenWindow),
                        OrionMenuAction("Rename", { rename = entry }, OrionIcons.Editor, dividerAfter = true),
                        OrionMenuAction("Delete", { delete = entry }, OrionIcons.Delete, destructive = true),
                    ), { actionsFor = null })
                }
                if (i < shown.lastIndex) RowDivider()
            }
        }
        SearchBox(query, { query = it }, "Search names in $projectName",
            Modifier.fillMaxWidth().padding(vertical = 6.dp))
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
    delete?.let { entry ->
        OrionAlert("Delete ${entry.name}?", { delete = null }, listOf(
            AlertAction("Cancel", {}),
            AlertAction("Delete", { model.delete(entry, origin = origin) }, destructive = true),
        ), message = if (entry.isDirectory) "The folder and everything in it will be deleted." else "The file will be deleted.")
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    Text(label, Modifier.clickable(enabled = !current, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        style = OrionType.code.copy(fontSize = 14.sp, color = if (current) OrionColors.label else OrionColors.accent), maxLines = 1)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(entry: WorkspaceEntry, changes: Map<String, GitFile>, showPath: Boolean, open: () -> Unit, actions: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
        .combinedClickable(role = Role.Button, onClick = open, onLongClickLabel = "File actions", onLongClick = actions)
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (entry.isDirectory) {
            Box(Modifier.width(28.dp)) { Icon(OrionIcons.Files, null, Modifier.size(22.dp), tint = Color(0xFF64B5FF)) }
        } else {
            val (label, color) = fileBadge(entry.name)
            Text(label, Modifier.width(28.dp), style = OrionType.code.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color, maxLines = 1)
        }
        Text(if (showPath) entry.relativePath else entry.name, Modifier.weight(1f),
            style = if (entry.isDirectory) OrionType.body.copy(fontSize = 16.sp) else OrionType.code.copy(fontSize = 14.5.sp),
            color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
// Editor

@Composable
internal fun EditorWindow(state: ProjectState, model: WorkspaceViewModel, projectName: String) {
    val origin = LocalActionWindow.current
    val document = state.document ?: return
    val view = LocalView.current
    val nav = LocalWindowNav.current
    var discard by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (document.isDirty) discard = true else model.closeDocument(origin = origin) }
    BackHandler(onBack = close)
    var value by remember(document.relativePath) { mutableStateOf(TextFieldValue(document.text)) }
    LaunchedEffect(document.text) {
        if (value.text != document.text) {
            val end = minOf(value.selection.end, document.text.length)
            value = TextFieldValue(document.text, TextRange(end))
        }
    }
    val history = remember(document.relativePath) { ArrayDeque<TextFieldValue>() }
    fun change(next: TextFieldValue) {
        if (next.text != value.text) {
            history.addLast(value)
            if (history.size > 200) history.removeFirst()
            model.edit(next.text, origin = origin)
        }
        value = next
    }
    val keyboard = rememberKeyboardVisible()
    val name = document.relativePath.substringAfterLast('/')
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) {
                Row(Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2)
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, Modifier.weight(1f, fill = false), style = OrionType.code.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (document.isDirty) Box(Modifier.size(8.dp).background(OrionColors.label, CircleShape).semantics { contentDescription = "Unsaved" })
                }
            }
            if (document.isDirty) PillButton("Save", { model.save(origin = origin) }, style = PillStyle.Primary)
            Box {
                ShellIcon(OrionIcons.More, "File actions", { menu = true }, fill = Color.Transparent)
                if (menu) OrionContextMenu(listOf(
                    OrionMenuAction("Save", { model.save(origin = origin) }, OrionIcons.Check),
                    OrionMenuAction("Close file", close, OrionIcons.CloseWindow),
                ), { menu = false })
            }
        }
        Text((listOf(projectName) + document.relativePath.split('/')).joinToString(" / "),
            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.secondaryLabel), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
            CodeEditor(value, ::change, document.relativePath)
        }
        if (keyboard) {
            KeyBar(OrionKeyTool.Editor, nav?.title ?: name, onSwitchWindow = { nav?.overview?.invoke() },
                onHide = { hideKeyboard(view) }, onKey = { stroke ->
                    when (stroke.key) {
                        "Undo" -> history.removeLastOrNull()?.let { previous -> value = previous; model.edit(previous.text, origin = origin) }
                        "ArrowLeft" -> value = value.copy(selection = TextRange((value.selection.min - 1).coerceAtLeast(0)))
                        "ArrowRight" -> value = value.copy(selection = TextRange((value.selection.max + 1).coerceAtMost(value.text.length)))
                        else -> change(value.insert(if (stroke.key == "Tab") "    " else stroke.key))
                    }
                }, windowIcon = { Icon(OrionIcons.Editor, null, Modifier.size(16.dp), tint = OrionColors.label) })
        } else {
            val line = value.text.take(value.selection.start).count { it == '\n' } + 1
            val column = value.selection.start - (value.text.lastIndexOf('\n', value.selection.start - 1) + 1) + 1
            Text("Ln $line, Col $column · ${value.text.count { it == '\n' } + 1} lines", Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                style = OrionType.secondary.copy(fontSize = 12.sp))
        }
    }
    if (discard) OrionAlert("Discard unsaved edits?", { discard = false }, listOf(
        AlertAction("Keep editing", {}, primary = true),
        AlertAction("Discard", { model.closeDocument(origin = origin) }, destructive = true),
    ))
}

private fun TextFieldValue.insert(text: String): TextFieldValue {
    val start = selection.min
    val next = this.text.replaceRange(start, selection.max, text)
    return TextFieldValue(next, TextRange(start + text.length))
}

/**
 * Code needs exact characters and no word suggestions. The password variation is the input type keyboards
 * reliably honour for that; the text itself stays visible because no visual mask is applied.
 */
private val EditorKeyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)

/** Monospaced code with line numbers that stay aligned when long lines wrap. */
@Composable
private fun CodeEditor(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, path: String) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val highlight = remember(path) { SyntaxHighlight(path.substringAfterLast('.', "").lowercase()) }
    val style = OrionType.code.copy(fontSize = 13.5.sp, lineHeight = 21.sp, color = OrionColors.label)
    val density = LocalDensity.current
    val text = value.text
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    val gutter = (lines.toString().length * 9 + 14).dp
    // The field fills at least the pane, so a tap below the last line still places the cursor.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val paneHeight = maxHeight
    Row(Modifier.fillMaxSize().verticalScroll(windowScrollState("editor:$path")).padding(start = 4.dp, top = 12.dp, bottom = 12.dp)) {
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
                    Box(Modifier.fillMaxWidth().height(height).padding(end = 8.dp), contentAlignment = Alignment.TopEnd) {
                        Text("$i", style = style.copy(color = if (current) OrionColors.label else OrionColors.secondaryLabel.copy(alpha = .45f)))
                    }
                    start = end + 1
                }
            }
        } else Spacer(Modifier.width(gutter))
        BasicTextField(value, onChange, Modifier.weight(1f).heightIn(min = paneHeight - 24.dp).padding(end = 12.dp), textStyle = style,
            cursorBrush = SolidColor(OrionColors.accent), keyboardOptions = EditorKeyboard,
            visualTransformation = highlight, onTextLayout = { layout = it })
    }
    }
}

/** Light, language-agnostic highlighting: comments, strings, numbers, keywords, types and calls. */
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

// ---------------------------------------------------------------------------------------------
// Terminal

@Composable
internal fun TerminalWindow(session: TerminalSession?, restart: () -> Unit, androidShell: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolChip(if (session == null) "No shell" else "bash", {}, selected = session != null)
            Box {
                ToolChip("+", { menu = true })
                if (menu) OrionContextMenu(listOf(
                    OrionMenuAction("New Linux shell here", restart, OrionIcons.Terminal),
                    OrionMenuAction("Android shell here", androidShell, OrionIcons.Phone),
                ), { menu = false })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
            if (session == null) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No shell is running in this window.", style = OrionType.secondary.copy(fontSize = 15.sp))
                    Spacer(Modifier.height(12.dp))
                    PillButton("Start a shell", restart, style = PillStyle.Primary)
                }
            } else TerminalContent(session, Modifier.fillMaxSize())
        }
    }
}

/** Turns a key bar press, with any sticky Ctrl or Alt, into the bytes a terminal expects. */

// ---------------------------------------------------------------------------------------------
// Git

@Composable
internal fun GitWindow(state: ProjectState, model: WorkspaceViewModel) {
    val origin = LocalActionWindow.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var message by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { model.refreshGit(origin = origin) }
    val git = remember(state.gitStatus) { parseGitStatus(state.gitStatus) }
    val numbers = remember(state.gitNumstat) { parseNumstat(state.gitNumstat) }
    val busy = state.gitBusy
    val subtitle = listOfNotNull(
        git.branch.ifBlank { null },
        if (git.ahead > 0) "↑${git.ahead} to push" else null,
        if (git.behind > 0) "↓${git.behind} to pull" else null,
        git.upstream?.substringBefore('/'),
    ).joinToString(" · ").ifEmpty { if (busy) "Reading the repository…" else "Not a Git repository yet" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            ToolTitle("Git", subtitle, monoSubtitle = true) {
                if (git.upstream != null) {
                    PillButton("Pull", { model.pull(origin = origin) }, enabled = !busy)
                    PillButton(if (git.ahead > 0) "Push ${git.ahead}" else "Push", { model.push(origin = origin) },
                        style = if (git.ahead > 0) PillStyle.Primary else PillStyle.Neutral, enabled = !busy)
                } else ShellIcon(OrionIcons.Reload, "Refresh", { model.refreshGit(origin = origin) }, fill = Color.Transparent)
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp), color = OrionColors.accent, trackColor = OrionColors.surface2) }
        item {
            SegmentedControl(listOf("Changes", "History", "Branches"), tab, { tab = it }, trackColor = OrionColors.surface1, segmentHeight = 34.dp)
        }
        when (tab) {
            0 -> {
                val staged = git.files.count { it.staged }
                item {
                    SectionHeader("Your edits on ${git.branch.ifBlank { "this branch" }}", trailing = {
                        if (git.files.any { !it.staged }) ShellAction("Stage all") { model.stage(true, origin = origin) }
                    })
                }
                item {
                    Pane {
                        if (git.files.isEmpty()) Text(if (busy) "Reading changes…" else "No changes. Edits you and your agents make appear here.",
                            Modifier.padding(18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
                        git.files.forEachIndexed { i, file ->
                            GitFileRow(file, numbers[file.path.trimEnd('/')], enabled = !busy) { model.stagePath(file.path, !file.staged, origin = origin) }
                            if (i < git.files.lastIndex) RowDivider(56)
                        }
                        if (git.files.isNotEmpty()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                BasicTextField(message, { message = it }, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(OrionColors.surface2).padding(horizontal = 14.dp, vertical = 13.dp),
                                    textStyle = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.label),
                                    cursorBrush = SolidColor(OrionColors.accent),
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                                        imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                                    // The Commit button is under the keyboard while typing, so the keyboard's action key commits.
                                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = {
                                        if (!busy && staged > 0 && message.isNotBlank()) { model.commit(message.trim(), origin = origin); message = "" }
                                    }),
                                    singleLine = true,
                                    decorationBox = { input ->
                                        Box {
                                            if (message.isEmpty()) Text("Commit message", style = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.secondaryLabel))
                                            input()
                                        }
                                    })
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("$staged of ${git.files.size} ${if (git.files.size == 1) "file" else "files"} staged",
                                        Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 15.sp))
                                    PillButton("Commit", { model.commit(message.trim(), origin = origin); message = "" }, style = PillStyle.Primary,
                                        enabled = !busy && staged > 0 && message.isNotBlank())
                                }
                            }
                        }
                    }
                }
                val agentBranches = state.gitBranches.lineSequence().mapNotNull { it.split('\t').getOrNull(1) }
                    .filter { name -> agentPrefixes.any { name.startsWith(it) } }.toList()
                if (agentBranches.isNotEmpty()) {
                    item { SectionHeader("Agent branches · each agent works in its own copy") }
                    item {
                        Pane {
                            agentBranches.forEachIndexed { i, branch ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    IconTile { Text(agentMonogram(branch.substringBefore('/').replaceFirstChar { it.uppercase() }), style = OrionType.rowTitle) }
                                    Text(branch, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.sp), color = OrionColors.label, maxLines = 1)
                                }
                                if (i < agentBranches.lastIndex) RowDivider(70)
                            }
                        }
                    }
                }
            }
            1 -> {
                val commits = state.gitLog.lineSequence().filter(String::isNotBlank).map { it.split('\t') }.filter { it.size >= 4 }.toList()
                item {
                    Pane {
                        if (commits.isEmpty()) Text("No commits yet.", Modifier.padding(18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
                        commits.forEachIndexed { i, (hash, age, author, subject) ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(subject, style = OrionType.body.copy(fontSize = 15.sp), color = OrionColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(hash, style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.accentText))
                                    Text("$author · $age", style = OrionType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (i < commits.lastIndex) RowDivider(14)
                        }
                    }
                }
            }
            else -> {
                val branches = state.gitBranches.lineSequence().map { it.split('\t') }.filter { it.size >= 2 && it[1].isNotBlank() }.toList()
                item {
                    Pane {
                        if (branches.isEmpty()) Text("No branches yet. Make a first commit to create one.", Modifier.padding(18.dp),
                            style = OrionType.secondary.copy(fontSize = 15.sp))
                        branches.forEachIndexed { i, parts ->
                            val current = parts[0].trim() == "*"
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(OrionIcons.Git, null, Modifier.size(18.dp), tint = if (current) OrionColors.accent else OrionColors.secondaryLabel)
                                Text(parts[1], Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.5.sp), color = OrionColors.label, maxLines = 1)
                                parts.getOrNull(2)?.takeIf(String::isNotBlank)?.let { Text(it, style = OrionType.secondary) }
                                if (current) Text("current", style = OrionType.secondary.copy(color = OrionColors.accentText))
                            }
                            if (i < branches.lastIndex) RowDivider(42)
                        }
                    }
                }
            }
        }
    }
}

private val agentPrefixes = listOf("codex/", "claude/", "agent/", "grok/", "gemini/", "antigravity/", "orion/")

@Composable
private fun GitFileRow(file: GitFile, numbers: Pair<Int, Int>?, enabled: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, role = Role.Checkbox, onClick = toggle)
        .semantics { contentDescription = "${file.path}, ${if (file.staged) "staged" else "not staged"}" }
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
            .then(if (file.staged) Modifier.background(OrionColors.accent) else Modifier.border(2.dp, OrionColors.surface4, RoundedCornerShape(8.dp))),
            contentAlignment = Alignment.Center) {
            if (file.staged) Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.label)
        }
        Text(file.path.trimEnd('/'), Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.5.sp), color = OrionColors.label,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (numbers != null) {
            Text("+${numbers.first}", style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.finished))
            Text("-${numbers.second}", style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.failedText))
        }
        Text(file.letter, style = OrionType.code.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = letterColor(file.letter))
    }
}

// ---------------------------------------------------------------------------------------------
// Build & Run

@Composable
internal fun BuildWindow(state: ProjectState, model: WorkspaceViewModel, store: ShellStore, window: ShellWindow, projects: List<Project>) {
    val origin = LocalActionWindow.current
    var stopping by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) {
        if (it != null) model.exportApk(it, origin = origin)
    }
    val shell by store.state.collectAsStateWithLifecycle()
    val recent = shell.jobs.filter { it.projectId == window.projectId && it.kind == JobKind.Build }
        .sortedByDescending { it.updatedAt }.take(5)
    val task = state.projectTask
    val idle = !state.building && task?.active != true
    val status = when {
        task == null -> if (state.commands.run.isBlank()) "Set a Run command to start" else "Runs in Ubuntu on this phone"
        task.exitCode != null && task.stopping -> "${task.action.label} stopped"
        task.exitCode == 0 -> "${task.action.label} finished"
        task.exitCode != null -> "${task.action.label} exited with status ${task.exitCode}"
        task.stopping -> "Stopping…"
        else -> "${task.action.label} running…"
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(windowScrollState("build")),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolTitle("Build & Run", projects.nameOf(window.projectId),
                leading = { ProjectMark(projects, window.projectId, TileSize.Project) })
            SectionHeader("Targets")
            Pane {
                Row(Modifier.fillMaxWidth().background(OrionColors.accent.copy(alpha = .10f)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile { Icon(OrionIcons.Phone, null, Modifier.size(22.dp), tint = OrionColors.label) }
                    Column(Modifier.weight(1f)) {
                        Text("Linux ARM64 · this phone", style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                        Text(status, style = OrionType.secondary.copy(fontSize = 13.5.sp,
                            color = if (task?.active == true) OrionColors.accentText else OrionColors.secondaryLabel), maxLines = 1)
                    }
                    if (task?.active == true && task.terminal != null) RoundAction(OrionIcons.StopJob, "Stop", { stopping = true }, primary = false, enabled = !task.stopping)
                    else RoundAction(OrionIcons.Play, "Run", { model.runProjectCommand(ProjectAction.Run, origin = origin) }, primary = true,
                        enabled = idle && state.commands.run.isNotBlank())
                }
                CommandField("Build", state.commands.build) { editing = true }
                CommandField("Run", state.commands.run) { editing = true }
                Spacer(Modifier.height(4.dp))
                if (state.canBuildApk || state.apk != null || state.building) {
                    RowDivider(0)
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconTile { Text(".apk", style = OrionType.code.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = OrionColors.label) }
                        Column(Modifier.weight(1f)) {
                            Text("Android APK · this phone", style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                            Text(if (state.building) "Building…" else state.apk?.name ?: "Builds an installable APK",
                                style = OrionType.secondary.copy(fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        RoundAction(OrionIcons.Build, "Build APK", { model.build(origin = origin) }, primary = false, enabled = idle)
                    }
                    if (state.apk != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Install", { model.install(origin = origin) })
                        PillButton("Launch", { model.launchApk(origin = origin) })
                        PillButton("Save APK", { export.launch(state.apk.name) })
                    }
                }
            }
            if (task != null || state.building || state.buildLog.isNotBlank()) {
                SectionHeader("Output")
                Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
                    when {
                        task?.terminal != null -> TerminalContent(task.terminal, Modifier.fillMaxSize(), keys = task.active)
                        task != null -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = OrionColors.accent)
                        else -> Text(state.buildLog.takeLast(20_000), Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                            style = OrionType.terminal.copy(color = OrionColors.label))
                    }
                }
            }
            if (recent.isNotEmpty()) {
                SectionHeader("Recent")
                Pane {
                    recent.forEachIndexed { i, job ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatusGlyph(job.state, size = 20.dp)
                            val seconds = ((job.updatedAt - job.startedAt) / 1000).coerceAtLeast(0)
                            val detail = if (job.state == OrionJobState.Failed) job.summary
                                else if (seconds < 120) "$seconds s" else "${seconds / 60} min"
                            Text(listOf(job.title, detail).filter(String::isNotBlank).joinToString(" · "), Modifier.weight(1f),
                                style = OrionType.body.copy(fontSize = 15.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(job.age(), style = OrionType.secondary)
                        }
                        if (i < recent.lastIndex) RowDivider(46)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton("Build", { model.runProjectCommand(ProjectAction.Build, origin = origin) }, Modifier.weight(1f), primary = false,
                enabled = idle && state.commands.build.isNotBlank())
            BigButton("Run on phone", { model.runProjectCommand(ProjectAction.Run, origin = origin) }, Modifier.weight(1.4f), primary = true,
                enabled = idle && state.commands.run.isNotBlank())
        }
    }
    if (stopping) OrionAlert("Stop this command?", { stopping = false }, listOf(
        AlertAction("Cancel", {}),
        AlertAction("Stop", { model.stopProjectCommand(origin = origin) }, destructive = true),
    ), message = "Work running in this process will end.")
    if (editing) ProjectCommandsDialog(state.commands, { editing = false }) {
        model.saveCommands(it, origin = origin)
        editing = false
    }
}

@Composable
private fun CommandField(label: String, command: String, edit: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = OrionType.secondary.copy(fontSize = 14.sp))
        Text(command.ifBlank { "Tap to set a $label command" }, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color.Black).clickable(role = Role.Button, onClick = edit).padding(horizontal = 14.dp, vertical = 12.dp),
            style = OrionType.code.copy(fontSize = 14.sp, color = if (command.isBlank()) OrionColors.secondaryLabel else OrionColors.label),
            maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------
// Agents

@Composable
internal fun AgentsWindow(state: ProjectState, model: WorkspaceViewModel, store: ShellStore, window: ShellWindow) {
    val origin = LocalActionWindow.current
    val session = state.agent
    if (session != null) {
        val provider = Agent.entries.firstOrNull { it.name == window.ui["provider"] }
        Column(Modifier.fillMaxSize()) {
            if (provider != null && window.ui["setup"] != "true") Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.width(170.dp)) {
                    SegmentedControl(listOf("Chat", "Terminal"), 1, { if (it == 0) model.switchAgentView(window, provider, chat = true) },
                        trackColor = OrionColors.surface1, segmentHeight = 32.dp)
                }
            }
            TerminalContent(session, Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1))
        }
        return
    }
    val shell by store.state.collectAsStateWithLifecycle()
    val signIn by model.signIn.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf<Agent?>(null) }
    // Read the tools' saved sign-ins whenever the picker or the sign-in sheet changes.
    val signedInState = remember(picker, setup, signIn?.phase) { Agent.entries.associateWith { model.isSignedIn(it) } }
    var custom by remember { mutableStateOf(false) }
    fun providerOf(job: ShellJob) = job.details["provider"] ?: shell.windows.firstOrNull { it.id == job.windowId }?.ui?.get("provider")
    val sessions = shell.jobs.filter { it.kind == JobKind.Agent && it.projectId == window.projectId }
        .sortedWith(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
    val providers = sessions.mapNotNull(::providerOf).distinct()
    val chosen = providers.getOrNull(filter - 1)
    val shown = sessions.filter { chosen == null || providerOf(it) == chosen }
    val counts = listOf(
        "${sessions.count { it.state == OrionJobState.Running }} running",
        "${sessions.count { it.state == OrionJobState.NeedsYou }} need you",
        "${sessions.count { it.state == OrionJobState.Interrupted }} interrupted",
    ).filterNot { it.startsWith("0 ") }.joinToString(" · ").ifEmpty { "${sessions.size} sessions" }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            ToolTitle("Agents", counts) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(OrionColors.accent).clickable(role = Role.Button) { picker = true }
                    .semantics { contentDescription = "New agent session" }, contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.Add, null, Modifier.size(24.dp), tint = OrionColors.label)
                }
            }
        }
        if (providers.size > 1) item {
            SegmentedControl(listOf("All ${sessions.size}") + providers.map { p -> "${Agent.entries.firstOrNull { it.name == p }?.label ?: p} ${sessions.count { providerOf(it) == p }}" },
                filter, { filter = it }, trackColor = OrionColors.surface1, segmentHeight = 34.dp)
        }
        if (sessions.isEmpty()) item {
            Pane {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("No agent sessions in this project yet.", style = OrionType.body.copy(fontSize = 16.sp), color = OrionColors.label)
                    Text("Start Claude Code, Codex or another coding agent. Each session runs in this project's Linux workspace.",
                        style = OrionType.secondary.copy(fontSize = 14.sp))
                    PillButton("Start a session", { picker = true }, style = PillStyle.Primary)
                }
            }
        }
        listOf("Needs you" to listOf(OrionJobState.NeedsYou), "Running" to listOf(OrionJobState.Running),
            "Interrupted" to listOf(OrionJobState.Interrupted), "Recent" to listOf(OrionJobState.Failed, OrionJobState.Finished)).forEach { (label, states) ->
            val group = shown.filter { it.state in states }.let { if (label == "Recent") it.take(10) else it }
            if (group.isNotEmpty()) {
                item { SectionHeader("$label · ${group.size}") }
                item {
                    Pane {
                        group.forEachIndexed { i, job ->
                            val provider = providerOf(job)
                            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button) {
                                if (job.active) store.windows.focus(job.windowId, jump = true) else store.windows.openJob(job.id)
                            }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IconTile { Text(agentMonogram(provider ?: "AI"), style = OrionType.rowTitle.copy(fontWeight = FontWeight.Bold), color = OrionColors.label) }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(job.title, style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label, maxLines = 1)
                                        Text(job.age(), style = OrionType.secondary)
                                    }
                                    if (job.summary.isNotBlank()) Text(job.summary, style = OrionType.secondary.copy(fontSize = 14.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                StatusGlyph(job.state, size = 20.dp)
                            }
                            if (i < group.lastIndex) RowDivider(70)
                        }
                    }
                }
            }
        }
    }
    if (picker) OrionSheet("New agent session", { picker = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("The session starts in this window, inside the project's Linux workspace.", style = OrionType.secondary.copy(fontSize = 14.sp))
            Pane(color = OrionColors.surface2) {
                Agent.entries.forEachIndexed { i, provider ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) { picker = false; model.agent(provider, origin = origin) }
                        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconTile { Text(agentMonogram(provider.name), style = OrionType.rowTitle.copy(fontWeight = FontWeight.Bold), color = OrionColors.label) }
                        Column(Modifier.weight(1f)) {
                            Text(provider.label, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                            if (signedInState[provider] == true) Text("Saved sign-in", style = OrionType.secondary.copy(color = OrionColors.finished))
                        }
                        PillButton(if (signedInState[provider] == true) "Account" else "Set up", { picker = false; setup = provider }, style = PillStyle.Tinted)
                    }
                    if (i < Agent.entries.lastIndex) RowDivider(68)
                }
            }
            PillButton("Run a custom command", { picker = false; custom = true }, Modifier.fillMaxWidth())
        }
    }
    setup?.let { provider -> AgentSetupSheet(provider, model, signedInState[provider]) { setup = null } }
    if (LocalWindowActive.current) signIn?.let { state -> AgentSignInSheet(state, model) }
    if (custom) TextPrompt("Custom agent command", "Command", "Run", { custom = false }, code = true) {
        custom = false
        model.customAgent(it, origin = origin)
    }
}

/** Installation and sign-in are done by the provider's own CLI. Orion never sees the password. */
@Composable
private fun AgentSetupSheet(provider: Agent, model: WorkspaceViewModel, signedIn: Boolean?, dismiss: () -> Unit) {
    val origin = LocalActionWindow.current
    OrionSheet("Set up ${provider.label}", dismiss, showTitle = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface3), contentAlignment = Alignment.Center) {
                Text(agentMonogram(provider.name), style = OrionType.sheetTitle)
            }
            Text("Set up ${provider.label}", style = OrionType.largeTitle)
            Text("${provider.label} installs into Orion's Linux home and signs you in itself. Orion opens its page and passes the result back.",
                style = OrionType.secondary.copy(fontSize = 15.sp))
            Pane(color = OrionColors.surface2) {
                SetupStep(1, "Install or update", "Downloads the official ${provider.binary} command-line tool.") {
                    PillButton("Install", { dismiss(); model.installAgent(provider, origin = origin) }, style = PillStyle.Primary)
                }
                RowDivider(56)
                if (signedIn == true) SetupStep(2, "Saved sign-in", "${provider.label} has a saved sign-in in Orion's Linux home.") {
                    Column(horizontalAlignment = Alignment.End) {
                        PillButton("Start", { dismiss(); model.agent(provider, origin = origin) }, style = PillStyle.Primary)
                        PillButton("Sign in again", { dismiss(); model.startSignIn(provider, origin) }, style = PillStyle.Plain)
                    }
                } else SetupStep(2, "Sign in", if (provider.signInPlan().kind == SignInKind.Interactive)
                    "Sign in through the provider’s terminal and your Android browser."
                    else "Approve in your browser with a one-time code.") {
                    PillButton("Sign in", { dismiss(); model.startSignIn(provider, origin) })
                }
            }
            PillButton("Provider documentation", { model.openDocs(provider.documentation) }, style = PillStyle.Plain)
        }
    }
}

@Composable
private fun SetupStep(number: Int, title: String, detail: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(OrionColors.accent), contentAlignment = Alignment.Center) {
            Text("$number", style = OrionType.rowTitle, color = OrionColors.label)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
            Text(detail, style = OrionType.secondary.copy(fontSize = 13.5.sp))
        }
        action()
    }
}


/**
 * The AgentSignIn screen: the tool's own sign-in, shown natively. Device-code tools show a code to enter
 * on the provider's page; Claude Code asks for the code its page shows after approval.
 */
@Composable
private fun AgentSignInSheet(state: SignInState, model: WorkspaceViewModel) {
    val origin = LocalActionWindow.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val plan = remember(state.agent) { state.agent.signInPlan() }
    var pasted by remember(state.attempt) { mutableStateOf("") }
    var sent by rememberSaveable(state.attempt) { mutableStateOf(false) }
    val open: () -> Unit = {
        state.code?.let { code ->
            val clip = android.content.ClipData.newPlainText("One-time sign-in code", code)
            clip.description.extras = android.os.PersistableBundle().apply {
                // The Android clipboard key is also safe on releases before its API 33 constant.
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
        }
        state.url?.let(model::openDocs)
        Unit
    }
    OrionSheet("Sign in to ${state.agent.label}", { model.cancelSignIn() }, showTitle = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.phase == SignInPhase.SignedIn) "Done" else "Cancel",
                    Modifier.clickable(role = Role.Button) { model.cancelSignIn() }.padding(vertical = 6.dp),
                    style = OrionType.body.copy(fontSize = 17.sp), color = OrionColors.accent)
                Spacer(Modifier.weight(1f))
                Text(plan.command, style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.secondaryLabel), maxLines = 1)
            }
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface3), contentAlignment = Alignment.Center) {
                Text(agentMonogram(state.agent.name), style = OrionType.sheetTitle)
            }
            Text(if (state.phase == SignInPhase.SignedIn) "Signed in to ${state.agent.label}" else "Sign in to ${state.agent.label}",
                style = OrionType.largeTitle, textAlign = TextAlign.Center)
            Text("${state.agent.label} signs you in itself. Orion opens the page and never sees your password.",
                style = OrionType.secondary.copy(fontSize = 15.sp), textAlign = TextAlign.Center)
            Pane(color = OrionColors.surface2) {
                val started = state.url != null || state.phase == SignInPhase.SignedIn
                StepRow(done = started, number = 1, title = when {
                    started -> "${state.agent.label} started sign-in"
                    state.phase == SignInPhase.Failed -> "Sign-in stopped"
                    else -> "Starting ${state.agent.label}…"
                },
                    detail = plan.command, mono = true, busy = state.url == null && state.phase == SignInPhase.Starting)
                RowDivider(56)
                when (plan.kind) {
                    SignInKind.DeviceCode -> StepRow(done = state.phase == SignInPhase.SignedIn, number = 2,
                        title = "Enter this code on the sign-in page", detail = "Use this phone or any other device.") {
                        if (state.code != null) Text(state.code, Modifier.padding(top = 8.dp).clip(RoundedCornerShape(10.dp))
                            .background(Color.Black).padding(horizontal = 14.dp, vertical = 8.dp),
                            style = OrionType.code.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = OrionColors.label))
                        if (state.url != null) Text(state.url, Modifier.padding(top = 6.dp),
                            style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.accentText), maxLines = 2)
                    }
                    else -> StepRow(done = state.phase == SignInPhase.SignedIn, number = 2,
                        title = "Approve, then paste the code", detail = "The page shows a code after you approve.") {
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OrionField(pasted, { pasted = it; sent = false }, "Paste code", Modifier.weight(1f), mono = true, keyboard = CodeKeyboard,
                                fill = OrionColors.surface1)
                            PillButton(if (sent) "Sent" else "Send", {
                                if (model.submitSignInCode(pasted)) { pasted = ""; sent = true }
                            },
                                style = PillStyle.Primary, enabled = pasted.isNotBlank() && state.phase == SignInPhase.Waiting)
                        }
                    }
                }
                RowDivider(56)
                StepRow(done = state.phase == SignInPhase.SignedIn, number = 3,
                    title = when (state.phase) {
                        SignInPhase.SignedIn -> "Signed in"
                        SignInPhase.Failed -> "Sign-in didn't finish"
                        else -> "Waiting for you to approve…"
                    },
                    detail = if (state.phase == SignInPhase.Failed) state.message else "${state.agent.label} saves its own sign-in in Orion's Linux home.",
                    busy = state.phase == SignInPhase.Waiting, failed = state.phase == SignInPhase.Failed)
            }
            when (state.phase) {
                SignInPhase.SignedIn -> BigButton("Start ${state.agent.label}", { model.cancelSignIn(); model.agent(state.agent, origin = origin) },
                    Modifier.fillMaxWidth(), primary = true)
                SignInPhase.Failed -> BigButton("Try again", { model.startSignIn(state.agent, origin) }, Modifier.fillMaxWidth(), primary = true)
                else -> BigButton(if (state.code != null) "Copy code and open sign-in page" else "Open sign-in page",
                    open, Modifier.fillMaxWidth(), primary = true, enabled = state.url != null)
            }
        }
    }
}

@Composable
private fun StepRow(done: Boolean, number: Int, title: String, detail: String, mono: Boolean = false, busy: Boolean = false,
                    failed: Boolean = false, extra: @Composable ColumnScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(when {
            failed -> OrionColors.failed
            done -> OrionColors.finished
            else -> OrionColors.accent
        }), contentAlignment = Alignment.Center) {
            when {
                done -> Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.label)
                busy -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = OrionColors.label, strokeWidth = 2.dp)
                else -> Text(if (failed) "!" else "$number", style = OrionType.rowTitle, color = OrionColors.label)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
            Text(detail, style = if (mono) OrionType.code.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel)
                else OrionType.secondary.copy(fontSize = 13.5.sp))
            extra()
        }
    }
}
