package com.legion.orion.rebuild.ui

import androidx.compose.animation.animateColorAsState

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
internal data class WindowNav(
    val title: String,
    val overview: () -> Unit,
    val returnTitle: String? = null,
    val onReturn: () -> Unit = {},
)
internal val LocalWindowNav = androidx.compose.runtime.compositionLocalOf<WindowNav?> { null }

internal fun hideKeyboard(view: View) {
    view.context.getSystemService(Context.INPUT_METHOD_SERVICE).let { it as InputMethodManager }
        .hideSoftInputFromWindow(view.windowToken, 0)
    view.rootView.findFocus()?.clearFocus()
}

// ---------------------------------------------------------------------------------------------
// Shared pieces

/**
 * One calm header for every tool: where you are, at most two actions that matter right now,
 * and a single menu for the rest.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ToolHeader(
    title: String,
    subtitle: String? = null,
    back: (() -> Unit)? = null,
    backLabel: String = "Back",
    onTitle: (() -> Unit)? = null,
    menuLabel: String = "More",
    menu: (() -> List<OrionMenuAction>)? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    val nav = com.legion.orion.rebuild.ui.shell.LocalShellNav.current.takeIf { back == null }
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = if (back != null || nav != null) 4.dp else 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (back != null) ShellIcon(OrionIcons.Back, backLabel, back, fill = Color.Transparent, size = 18.dp)
        if (nav != null) Box {
            ShellIcon(OrionIcons.Back, if (nav.waiting) "Sessions, one needs you" else "Sessions", nav.home, fill = Color.Transparent, size = 18.dp)
            if (nav.waiting) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp).background(OrionColors.needsYou, CircleShape))
        }
        if (leading != null) Box(Modifier.padding(end = 6.dp)) { leading() }
        Column(Modifier.weight(1f)
            // Holding a title gives the window's layout, like the title bar of a desktop window.
            .then(if (onTitle != null || nav?.layout != null) Modifier.clip(OrionShapes.control).combinedClickable(role = Role.Button,
                onClickLabel = if (onTitle == null) "Window layout" else null, onLongClickLabel = "Window layout",
                onLongClick = nav?.layout, onClick = onTitle ?: nav?.layout ?: {}) else Modifier)
            .padding(vertical = 4.dp)) {
            Text(title, style = OrionType.rowTitle.copy(fontSize = 18.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = OrionType.secondary.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
        if (menu != null) Box {
            ShellIcon(OrionIcons.More, menuLabel, { open = true }, fill = Color.Transparent, size = 19.dp)
            if (open) OrionContextMenu(menu() + listOfNotNull(nav?.layout?.let { OrionMenuAction("Window layout", it, OrionIcons.Split) }), { open = false })
        }
    }
}

@Composable
internal fun ToolTitle(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) = ToolHeader(title, subtitle, leading = leading, actions = trailing)

@Composable
internal fun ToolChip(label: String, onClick: () -> Unit, selected: Boolean = false, leading: (@Composable () -> Unit)? = null) {
    val fill by animateColorAsState(if (selected) OrionColors.surface3 else Color.Transparent, OrionMotion.move(155), label = "Tool selection")
    Row(Modifier.height(36.dp).clip(OrionShapes.pill).background(fill)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(start = if (leading != null) 6.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        leading?.invoke()
        Text(label, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = if (selected) OrionColors.label else OrionColors.secondaryLabel, maxLines = 1)
    }
}

/** A rounded surface1 card that fills the window width, as used for lists and panes in the designs. */
@Composable
internal fun Pane(modifier: Modifier = Modifier, color: Color = OrionColors.surface1, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(color), content = content)
}

@Composable
internal fun RowDivider(start: Int = 54) {
    Spacer(Modifier.fillMaxWidth().padding(start = start.dp).height(.5.dp).background(OrionColors.separator))
}

@Composable
private fun BigButton(label: String, onClick: () -> Unit, modifier: Modifier, primary: Boolean, enabled: Boolean = true) {
    Box(modifier.height(48.dp).clip(OrionShapes.card)
        .background(if (!enabled) OrionColors.surface2 else if (primary) OrionColors.accentFill else OrionColors.surface3)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            color = if (!enabled) OrionColors.secondaryLabel else if (primary) OrionColors.onAccent else OrionColors.label, maxLines = 1)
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

internal fun letterColor(letter: String) = when (letter) {
    "A", "U" -> OrionColors.finished
    "D", "!" -> OrionColors.failed
    "R" -> OrionColors.accentText
    else -> OrionColors.needsYou
}

internal fun fileBadge(name: String): Pair<String, Color> {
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

// FilesWindow & EditorWindow live in ToolWindowsFilesEditor.kt so Files and multi-tab Editor run independently.

// ---------------------------------------------------------------------------------------------
// Terminal

@Composable
internal fun TerminalWindow(
    session: TerminalSession?,
    restart: () -> Unit,
    androidShell: () -> Unit,
    extraTabs: List<TerminalTabState> = emptyList(),
    onAddTab: ((Boolean) -> Unit)? = null,
    onCloseTab: ((String) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    var activeTabId by rememberSaveable { mutableStateOf("main") }
    LaunchedEffect(extraTabs) {
        if (activeTabId != "main" && extraTabs.none { it.id == activeTabId }) activeTabId = "main"
    }
    val activeSession = if (activeTabId == "main") session
    else extraTabs.firstOrNull { it.id == activeTabId }?.session ?: session

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            ToolChip(if (session == null) "No shell" else "bash", { activeTabId = "main" }, selected = activeTabId == "main")
            extraTabs.forEachIndexed { idx, tab ->
                Row(
                    Modifier.height(36.dp).clip(OrionShapes.pill)
                        .background(if (activeTabId == tab.id) OrionColors.surface3 else Color.Transparent)
                        .clickable { activeTabId = tab.id }
                        .padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "${tab.label} ${idx + 2}",
                        style = OrionType.rowTitle.copy(fontSize = 13.5.sp),
                        color = if (activeTabId == tab.id) OrionColors.label else OrionColors.secondaryLabel,
                        maxLines = 1,
                    )
                    if (onCloseTab != null) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).clickable {
                                if (activeTabId == tab.id) activeTabId = "main"
                                onCloseTab(tab.id)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OrionIcons.Xmark, "Close tab", Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
                        }
                    }
                }
            }
          }
            Box {
                BarIcon(OrionIcons.Add, "New tab", size = 18.dp) { menu = true }
                if (menu) OrionContextMenu(listOf(
                    OrionMenuAction("New Linux shell tab", {
                        if (onAddTab != null && session != null) { onAddTab(false) } else restart()
                    }, OrionIcons.Terminal),
                    OrionMenuAction("New Android shell tab", {
                        if (onAddTab != null && session != null) { onAddTab(true) } else androidShell()
                    }, OrionIcons.Phone),
                ), { menu = false })
            }
        }
        // The terminal writes to the very first cell. Rounded clipping cuts off its prompt.
        Box(Modifier.weight(1f).fillMaxWidth().background(OrionColors.surface1)) {
            if (activeSession == null) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (activeTabId == "main") "No shell is running in this window." else "Starting shell tab…",
                        style = OrionType.secondary.copy(fontSize = 15.sp),
                    )
                    Spacer(Modifier.height(12.dp))
                    if (activeTabId == "main") PillButton("Start a shell", restart, style = PillStyle.Primary)
                }
            } else TerminalContent(activeSession, Modifier.fillMaxSize())
        }
    }
}

/** Turns a key bar press, with any sticky Ctrl or Alt, into the bytes a terminal expects. */

// ---------------------------------------------------------------------------------------------
// Git

internal data class DiffHunk(val header: String, val lines: List<String>)
internal data class DiffFile(val path: String, val hunks: List<DiffHunk>)

internal fun parseUnifiedDiff(raw: String): List<DiffFile> {
    if (raw.isBlank()) return emptyList()
    val files = mutableListOf<DiffFile>()
    var curPath: String? = null
    var curHunks = mutableListOf<DiffHunk>()
    var curHeader: String? = null
    var curLines = mutableListOf<String>()
    fun flushHunk() {
        val h = curHeader ?: return
        curHunks.add(DiffHunk(h, curLines.toList()))
        curHeader = null
        curLines = mutableListOf()
    }
    fun flushFile() {
        flushHunk()
        val p = curPath ?: return
        files.add(DiffFile(p, curHunks.toList()))
        curPath = null
        curHunks = mutableListOf()
    }
    for (line in raw.lineSequence()) {
        when {
            line.startsWith("diff --git ") -> {
                flushFile()
                curPath = line.substringAfter(" b/", line.substringAfterLast(' '))
            }
            line.startsWith("+++ ") -> {
                val p = line.removePrefix("+++ ").removePrefix("b/").trim()
                if (p != "/dev/null") curPath = p
            }
            line.startsWith("@@") -> {
                flushHunk()
                curHeader = line
            }
            curHeader != null -> curLines.add(line)
        }
    }
    flushFile()
    return files
}

@Composable
internal fun GitWindow(state: ProjectState, model: WorkspaceViewModel) {
    val origin = LocalActionWindow.current
    val workspace by model.state.collectAsStateWithLifecycle()
    val projectId = origin?.projectId ?: workspace.selected?.id.orEmpty()
    val projectName = origin?.projectId?.let { id -> workspace.projects.firstOrNull { it.id == id }?.name }
        ?: workspace.selected?.name ?: "Project"
    val (pinnedAccount, accountSummary) = remember(workspace.gitAccounts, workspace.projectGitBindings, projectId) {
        resolveProjectGitSummary(workspace.gitAccounts, workspace.projectGitBindings[projectId])
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var message by rememberSaveable { mutableStateOf("") }
    var newBranchPrompt by remember { mutableStateOf(false) }
    var revertTarget by remember { mutableStateOf<String?>(null) }
    var reviewNoteFor by remember { mutableStateOf<String?>(null) }
    var showAccountPicker by remember { mutableStateOf(false) }
    var showAccountsManager by remember { mutableStateOf(false) }
    var openDiff by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { model.refreshGit(origin = origin) }
    val git = remember(state.gitStatus) { parseGitStatus(state.gitStatus) }
    val numbers = remember(state.gitNumstat) { parseNumstat(state.gitNumstat) }
    val diffFiles = remember(state.gitDiff) { parseUnifiedDiff(state.gitDiff) }
    val busy = state.gitBusy
    val isRepo = git.branch.isNotBlank() || state.gitStatus.isNotBlank() || state.gitLog.isNotBlank() || state.gitBranches.isNotBlank()
    val staged = git.files.count { it.staged }
    val subtitle = listOfNotNull(
        projectName,
        if (git.ahead > 0) "${git.ahead} to push" else null,
        if (git.behind > 0) "${git.behind} to pull" else null,
    ).joinToString(" · ")
    Column(Modifier.fillMaxSize()) {
    ToolHeader(git.branch.ifBlank { "Git" }, subtitle, menuLabel = "Git actions", menu = { buildList {
        if (git.upstream != null) {
            add(OrionMenuAction("Pull", { model.pull(origin = origin) }, OrionIcons.Download))
            add(OrionMenuAction("Push", { model.push(origin = origin) }, OrionIcons.Share))
        }
        if (isRepo) {
            add(OrionMenuAction("Fetch", { model.fetch(origin = origin) }, OrionIcons.Reload))
            add(OrionMenuAction("Refresh", { model.refreshGit(origin = origin) }, OrionIcons.Reload, dividerAfter = true))
        }
        if (workspace.gitAccounts.isNotEmpty()) add(OrionMenuAction("Account for this project", { showAccountPicker = true }, OrionIcons.Git, subtitle = accountSummary))
        add(OrionMenuAction(if (workspace.gitAccounts.isEmpty()) "Sign in to a Git host" else "Manage accounts",
            { showAccountsManager = true }, OrionIcons.Add, dividerAfter = isRepo))
        if (isRepo) {
            add(OrionMenuAction("Pull as another account", { model.pull(origin = origin, forceAccountPicker = true) }))
            add(OrionMenuAction("Push as another account", { model.push(origin = origin, forceAccountPicker = true) }))
            if (staged > 0 && message.isNotBlank()) add(OrionMenuAction("Commit as another account", {
                model.commit(message.trim(), origin = origin, forceAccountPicker = true)
                message = ""
            }))
        }
    } }) {
        // Only the step this branch is waiting for.
        when {
            git.upstream == null -> Unit
            git.behind > 0 -> PillButton("Pull ${git.behind}", { model.pull(origin = origin) }, style = PillStyle.Primary, enabled = !busy)
            git.ahead > 0 -> PillButton("Push ${git.ahead}", { model.push(origin = origin) }, style = PillStyle.Primary, enabled = !busy)
        }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (busy) item { OrionLinearProgress(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) }
        if (!isRepo && !busy) {
            item {
                Pane {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Start tracking changes", style = OrionType.rowTitle.copy(fontSize = 17.sp))
                        Text("This folder has no Git repository. Initialize one to save commits and compare changes on this phone.", style = OrionType.secondary)
                        PillButton("Initialize Git repository", { model.initGit(origin) }, style = PillStyle.Primary)
                    }
                }
            }
            return@LazyColumn
        }
        item {
            SegmentedControl(listOf(if (git.files.isEmpty()) "Changes" else "Changes ${git.files.size}", "History", "Branches"), tab, { tab = it },
                trackColor = OrionColors.surface1, segmentHeight = 34.dp)
        }
        when (tab) {
            0 -> {
                item {
                    if (git.files.isEmpty()) Text(if (busy) "Reading changes…" else "Nothing to commit. Edits you and your agents make appear here.",
                        Modifier.padding(horizontal = 6.dp, vertical = 18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
                }
                git.files.forEach { file ->
                    val path = file.path.trimEnd('/')
                    item(key = "file-$path") {
                        val diff = diffFiles.firstOrNull { it.path == path }
                        Pane {
                            GitFileRow(file, numbers[path], enabled = !busy, expanded = openDiff == path,
                                open = { openDiff = if (openDiff == path) null else path }) { model.stagePath(file.path, !file.staged, origin = origin) }
                            if (openDiff == path) GitDiff(diff,
                                open = { model.openFileInEditor(path, origin, beside = true) },
                                tell = { reviewNoteFor = path },
                                revert = if (diff == null) null else ({ revertTarget = path }))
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
                                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { model.checkoutBranch(branch, origin = origin) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    IconTile { Text(agentMonogram(branch.substringBefore('/').replaceFirstChar { it.uppercase() }), style = OrionType.rowTitle) }
                                    Text(branch, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.sp), color = OrionColors.label, maxLines = 1)
                                    Text("Switch", style = OrionType.secondary.copy(color = OrionColors.accentText))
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
                    SectionHeader("Branches", trailing = {
                        ShellAction("+ New branch") { newBranchPrompt = true }
                    })
                }
                item {
                    Pane {
                        if (branches.isEmpty()) Text("No branches yet. Make a first commit to create one.", Modifier.padding(18.dp),
                            style = OrionType.secondary.copy(fontSize = 15.sp))
                        branches.forEachIndexed { i, parts ->
                            val current = parts[0].trim() == "*"
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .clickable(enabled = !current && !busy) { model.checkoutBranch(parts[1], origin = origin) }
                                .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(OrionIcons.Git, null, Modifier.size(18.dp), tint = if (current) OrionColors.accent else OrionColors.secondaryLabel)
                                Text(parts[1], Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.5.sp), color = OrionColors.label, maxLines = 1)
                                parts.getOrNull(2)?.takeIf(String::isNotBlank)?.let { Text(it, style = OrionType.secondary) }
                                Text(if (current) "current" else "Switch",
                                    style = OrionType.secondary.copy(color = OrionColors.accentText, fontWeight = FontWeight.SemiBold))
                            }
                            if (i < branches.lastIndex) RowDivider(42)
                        }
                    }
                }
            }
        }
    }
    if (tab == 0 && isRepo && git.files.isNotEmpty()) Row(Modifier.fillMaxWidth().background(OrionColors.surface1).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun commit() {
            if (busy || staged == 0 || message.isBlank()) return
            model.commit(message.trim(), origin = origin)
            message = ""
        }
        if (staged == 0) {
            Text("Tick the files to commit", Modifier.weight(1f).padding(start = 4.dp), style = OrionType.secondary.copy(fontSize = 14.sp))
            PillButton("Stage all", { model.stage(true, origin = origin) }, style = PillStyle.Tinted, enabled = !busy)
        } else {
            OrionField(message, { message = it }, "What changed?", Modifier.weight(1f), fill = OrionColors.surface2,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), onDone = ::commit)
            PillButton("Commit $staged", ::commit, style = PillStyle.Primary, enabled = !busy && message.isNotBlank())
        }
    }
    }
    if (newBranchPrompt) TextPrompt("New branch", "Branch name", "Create & switch", { newBranchPrompt = false }, code = true) { name ->
        newBranchPrompt = false
        model.checkoutBranch(name, create = true, origin = origin)
    }
    revertTarget?.let { path ->
        OrionAlert("Revert $path?", { revertTarget = null }, listOf(
            AlertAction("Cancel", {}),
            AlertAction("Revert file", { model.revertFile(path, origin) }, destructive = true),
        ), message = "Discards uncommitted edits to this file.")
    }
    reviewNoteFor?.let { path ->
        TextPrompt("Review note on $path", "Ask the agent to fix…", "Send to Agent", { reviewNoteFor = null }) { note ->
            reviewNoteFor = null
            model.handoffToAgent("Diff review note on `$path`:\n$note", origin)
        }
    }
    if (showAccountPicker && projectId.isNotBlank()) {
        ProjectGitAccountSheet(
            projectId = projectId,
            projectName = projectName,
            state = workspace,
            model = model,
            onManageAccounts = { showAccountsManager = true },
            onDismiss = { showAccountPicker = false },
        )
    }
    if (showAccountsManager) {
        GitAccountsManagerSheet(
            state = workspace,
            model = model,
            projectId = projectId.takeIf { it.isNotBlank() },
            onDismiss = { showAccountsManager = false },
        )
    }
}

private val agentPrefixes = listOf("codex/", "claude/", "agent/", "grok/", "gemini/", "antigravity/", "orion/")

@Composable
private fun GitFileRow(file: GitFile, numbers: Pair<Int, Int>?, enabled: Boolean, expanded: Boolean, open: () -> Unit, toggle: () -> Unit) {
    val name = file.path.trimEnd('/')
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = if (expanded) "Hide diff" else "Show diff", onClick = open)
        .padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(50.dp).clickable(enabled = enabled, role = Role.Checkbox, onClick = toggle)
            .semantics { contentDescription = "$name, ${if (file.staged) "staged" else "not staged"}" }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp))
                .then(if (file.staged) Modifier.background(OrionColors.accentFill) else Modifier.border(1.5.dp, OrionColors.surface4, RoundedCornerShape(7.dp))),
                contentAlignment = Alignment.Center) {
                if (file.staged) Icon(OrionIcons.Check, null, Modifier.size(13.dp), tint = OrionColors.onAccent)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(name.substringAfterLast('/'), style = OrionType.body.copy(fontSize = 15.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if ('/' in name) Text(name.substringBeforeLast('/'), style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (numbers != null) {
            Text("+${numbers.first}", style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.finished))
            Text("-${numbers.second}", style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.failedText))
        } else Text(file.letter, style = OrionType.code.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = letterColor(file.letter))
    }
}

/** The file's own changes, opened in place, with the three things you do after reading them. */
@Composable
private fun GitDiff(diff: DiffFile?, open: () -> Unit, tell: () -> Unit, revert: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        if (diff == null || diff.hunks.isEmpty()) Text("No line changes to show for this file.", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = OrionType.secondary)
        diff?.hunks?.forEach { hunk ->
            Text(hunk.header, Modifier.fillMaxWidth().background(OrionColors.surface2).padding(horizontal = 12.dp, vertical = 4.dp),
                style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel), maxLines = 1, overflow = TextOverflow.Ellipsis)
            hunk.lines.take(80).forEach { line ->
                val (fill, ink) = when {
                    line.startsWith("+") -> OrionColors.diffAdded to OrionColors.finished
                    line.startsWith("-") -> OrionColors.diffRemoved to OrionColors.failedText
                    else -> Color.Transparent to OrionColors.secondaryLabel
                }
                Text(line, Modifier.fillMaxWidth().background(fill).padding(horizontal = 12.dp, vertical = 1.dp), style = OrionType.code.copy(fontSize = 12.sp, color = ink))
            }
            if (hunk.lines.size > 80) Text("${hunk.lines.size - 80} more lines. Open the file to see them.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = OrionType.secondary)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Open", open, style = PillStyle.Plain)
            PillButton("Tell an agent", tell, style = PillStyle.Plain)
            Spacer(Modifier.weight(1f))
            if (revert != null) Box(Modifier.heightIn(min = 44.dp).clip(OrionShapes.control).clickable(role = Role.Button, onClick = revert)
                .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("Revert", style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.failedText)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Build & Run

@Composable
internal fun BuildWindow(state: ProjectState, model: WorkspaceViewModel, store: ShellStore, window: ShellWindow, projects: List<Project>) {
    val origin = LocalActionWindow.current
    var stopping by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var inspectedJob by remember { mutableStateOf<RestartReview?>(null) }
    var remoteHost by rememberSaveable(window.id) { mutableStateOf("") }
    val context = LocalContext.current
    var remotePrompt by remember { mutableStateOf(false) }
    val launch = LocalLaunch.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) {
        if (it != null) model.exportApk(it, origin = origin)
    }
    val shell by store.state.collectAsStateWithLifecycle()
    val rendered = shell
    val recent = rendered.jobs.filter { it.projectId == window.projectId && it.kind == JobKind.Build }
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
    val hasCommands = state.commands.build.isNotBlank() || state.commands.run.isNotBlank()
    Column(Modifier.fillMaxSize()) {
        ToolHeader("Build & Run", projects.nameOf(window.projectId), menuLabel = "Build options", menu = { buildList {
            add(OrionMenuAction("Edit commands", { if (idle) editing = true else model.notice("Stop the running command first") }, OrionIcons.Editor, dividerAfter = true))
            if (state.apk != null) {
                if (idle) add(OrionMenuAction("Build the APK again", { model.build(origin = origin) }, OrionIcons.Build))
                add(OrionMenuAction("Save APK to phone", { export.launch(state.apk.name) }, OrionIcons.Download))
            }
            add(OrionMenuAction("Device logs", {
                model.folderAt(window.projectId, "")?.let { proj ->
                    launch?.invoke(WindowType.Terminal, proj.id, null, false)
                    model.notice("In Terminal, tap + for an Android shell and run logcat")
                }
            }, OrionIcons.Terminal, dividerAfter = true))
            add(OrionMenuAction(if (remoteHost.isEmpty()) "Add a remote PC" else "Change remote PC", { remotePrompt = true }, OrionIcons.RemotePC, subtitle = remoteHost.ifEmpty { null }))
            if (remoteHost.isNotEmpty()) add(OrionMenuAction("Copy SSH address", {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SSH address", remoteHost))
            }, OrionIcons.Copy))
        } })
        Column(Modifier.weight(1f).verticalScroll(windowScrollState("build")).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hasCommands) Pane {
                if (state.commands.run.isNotBlank()) CommandField("Run", state.commands.run) { if (idle) editing = true }
                if (state.commands.build.isNotBlank()) CommandField("Build", state.commands.build) { if (idle) editing = true }
                if (task != null) Text(status, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), style = OrionType.secondary.copy(fontSize = 13.5.sp,
                    color = if (task.active) OrionColors.accentText else if ((task.exitCode ?: 0) != 0 && !task.stopping) OrionColors.failedText else OrionColors.secondaryLabel))
            } else Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("How does this project run?", style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label)
                Text("Add a run or build command once. It runs in Ubuntu on this phone.", style = OrionType.secondary.copy(fontSize = 14.5.sp))
            }
            if (state.canBuildApk || state.apk != null || state.building) Pane {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Android app", style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                        Text(if (state.building) "Building…" else state.apk?.name ?: "Builds an installable APK",
                            style = OrionType.secondary.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (state.building) Unit
                    else if (state.apk != null) {
                        PillButton("Install", { model.install(origin = origin) })
                        PillButton("Launch", { model.launchApk(origin = origin) }, style = PillStyle.Tinted)
                    } else PillButton("Build APK", { model.build(origin = origin) }, style = PillStyle.Tinted, enabled = idle)
                }
            }
            if (task != null || state.building || state.buildLog.isNotBlank()) {
                SectionHeader("Output", trailing = {
                    val errLines = remember(state.buildLog) {
                        state.buildLog.lineSequence().filter { it.contains("error", true) || it.contains("failed", true) }.take(8).joinToString("\n")
                    }
                    if (errLines.isNotBlank() || (task?.exitCode != null && task.exitCode != 0)) {
                        ShellAction("Send error to an agent") {
                            val snippet = errLines.ifBlank { state.buildLog.takeLast(1200) }
                            model.handoffToAgent("Build failed with:\n```\n$snippet\n```", origin)
                        }
                    }
                })
                Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
                    when {
                        task?.terminal != null -> TerminalContent(task.terminal, Modifier.fillMaxSize().padding(8.dp), keys = task.active)
                        task != null -> Box(Modifier.fillMaxWidth().padding(14.dp)) { OrionLinearProgress(modifier = Modifier.fillMaxWidth()) }
                        else -> Text(state.buildLog.takeLast(20_000), Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                            style = OrionType.terminal.copy(color = OrionColors.label))
                    }
                }
            }
            if (recent.isNotEmpty()) {
                SectionHeader("Recent builds")
                Pane {
                    recent.forEachIndexed { i, job ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { inspectedJob = RestartReview.capture(job, rendered, projects) }.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatusGlyph(job.state, size = 20.dp)
                            val seconds = ((job.updatedAt - job.startedAt) / 1000).coerceAtLeast(0)
                            val detail = if (job.state == OrionJobState.Failed) job.summary
                                else if (seconds < 120) "$seconds s" else "${seconds / 60} min"
                            Text(listOf(job.title, detail).filter(String::isNotBlank).joinToString(" · "), Modifier.weight(1f),
                                style = OrionType.body.copy(fontSize = 15.sp,
                                    color = if (job.state == OrionJobState.Failed) OrionColors.failedText else OrionColors.label),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(job.age(), style = OrionType.secondary)
                        }
                        if (i < recent.lastIndex) RowDivider(46)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // While something runs, the only useful button is Stop.
            if (task?.active == true) BigButton(if (task.stopping) "Stopping…" else "Stop", { stopping = true }, Modifier.weight(1f),
                primary = false, enabled = task.terminal != null && !task.stopping)
            else if (!hasCommands) BigButton("Set up commands", { editing = true }, Modifier.weight(1f), primary = true, enabled = idle)
            else {
                if (state.commands.build.isNotBlank()) BigButton("Build", {
                    model.runProjectCommand(ProjectAction.Build, origin = origin)
                }, Modifier.weight(1f), primary = state.commands.run.isBlank(), enabled = idle)
                if (state.commands.run.isNotBlank()) BigButton("Run", {
                    model.runProjectCommand(ProjectAction.Run, origin = origin)
                }, Modifier.weight(1.4f), primary = true, enabled = idle)
            }
        }
    }
    inspectedJob?.let { review ->
        val job = review.job
        val rawLog = remember(job.id, job.updatedAt) { model.jobLog(job).takeLast(12_000) }
        val errorExtract = remember(rawLog) {
            rawLog.lineSequence().filter {
                Regex("error|failed|exception|not found", RegexOption.IGNORE_CASE).containsMatchIn(it)
            }.take(10).joinToString("\n").ifBlank { rawLog.lineSequence().toList().takeLast(10).joinToString("\n") }
        }
        OrionSheet(job.title, { inspectedJob = null }, subtitle = job.state.label) {
            if (errorExtract.isNotBlank()) {
                Text(errorExtract, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(OrionColors.surface2).padding(12.dp),
                    style = OrionType.code.copy(fontSize = 12.5.sp,
                        color = if (job.state == OrionJobState.Failed) OrionColors.failedText else OrionColors.label))
                Spacer(Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Open log beside Agent", {
                    inspectedJob = null
                    model.handoffToAgent("${job.title} output:\n```\n$errorExtract\n```", origin)
                }, style = PillStyle.Primary)
                if (job.state == OrionJobState.Failed && job.restartable) {
                    PillButton("Re-run", { inspectedJob = null; model.restartJob(review) })
                }
            }
        }
    }
    if (remotePrompt) TextPrompt("SSH address for this window", "user@host", "Set address", { remotePrompt = false }, code = true) { target ->
        remoteHost = target.trim()
        remotePrompt = false
        model.notice("Copy this address to use with SSH in Terminal.")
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
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Edit commands", onClick = edit)
        .padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.width(44.dp), style = OrionType.secondary.copy(fontSize = 14.sp))
        Text(command, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 13.5.sp, color = OrionColors.label), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------------------------------
// Agents

@Composable
internal fun TerminalWaitBar(now: () -> Unit, cancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(OrionColors.surface2).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Continue in Chat? A reply still being written here would stop.",
            Modifier.weight(1f), style = OrionType.secondary)
        PillButton("Stay", cancel)
        PillButton("Switch now", now, style = PillStyle.Primary)
    }
}

@Composable
internal fun AgentsWindow(state: ProjectState, model: WorkspaceViewModel, store: ShellStore, window: ShellWindow) {
    val origin = LocalActionWindow.current
    val session = state.agent
    val provider = Agent.entries.firstOrNull { it.name == window.ui["provider"] }
        ?.takeIf { window.ui["view"] == "terminal" && window.ui["setup"] != "true" }
    if (provider != null) {
        var conversations by rememberSaveable(window.id) { mutableStateOf(false) }
        var showPlugins by rememberSaveable(window.id) { mutableStateOf(false) }
        val blenderPluginProjects by model.blenderPluginProjects.collectAsStateWithLifecycle()
        val blenderEnabled = window.projectId?.let { it in blenderPluginProjects } == true
        val chooseSession = window.ui["agentChooseChatSession"] == "1"
        Column(Modifier.fillMaxSize().background(OrionColors.bg)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < 320.dp
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (compact) 6.dp else 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
                ) {
                    if (compact) Spacer(Modifier.weight(1f)) else {
                        ChatAgentBadge(provider, 26.dp)
                        Text(provider.label.removeSuffix(" CLI"), Modifier.weight(1f), style = OrionType.rowTitle.copy(fontSize = 14.sp),
                            color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.width(if (compact) 104.dp else 136.dp)) {
                        SegmentedControl(listOf("Chat", "Terminal"), 1, { if (it == 0) model.switchAgentView(window, provider, chat = true) },
                            trackColor = OrionColors.surface2, segmentHeight = 32.dp)
                    }
                    ShellIcon(OrionIcons.Chat, "Conversations", { conversations = true }, fill = Color.Transparent, side = 34.dp)
                    ShellIcon(
                        OrionIcons.Cube,
                        if (blenderEnabled) "Plugins, Blender on" else "Plugins",
                        { showPlugins = true },
                        fill = if (blenderEnabled) OrionColors.accentTint else Color.Transparent,
                        side = 34.dp,
                    )
                }
            }
            Spacer(Modifier.fillMaxWidth().height(.5.dp).background(OrionColors.separator))
            if (model.awaitingAgentTerminalExit(window.id)) {
                TerminalWaitBar({ model.leaveAgentTerminal(window.id) }) { model.cancelAgentTerminalHandoff(window.id) }
            }
            if (session != null) TerminalContent(session, Modifier.weight(1f).fillMaxWidth().background(OrionColors.surface1))
            val shell by store.state.collectAsStateWithLifecycle()
            val terminalRunning = shell.jobs.any { it.windowId == window.id && it.active && it.details[AGENT_TERMINAL] == "true" }
            if (session?.isRunning != true && !terminalRunning) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Open Terminal", { model.switchAgentView(window, provider, chat = false) }, style = PillStyle.Primary)
                }
            }
        }
        if (LocalWindowActive.current) {
            when {
                conversations || chooseSession -> AgentConversationPicker(
                    window, provider, model, store, chat = chooseSession, chooseSession = chooseSession,
                    dismiss = {
                        conversations = false
                        if (chooseSession) store.windows.saveUi(window.id, mapOf("agentChooseChatSession" to ""))
                    },
                )
                showPlugins -> {
                    val workspace by model.state.collectAsStateWithLifecycle()
                    AgentPluginsSheet(window.projectId, workspace.projects.nameOf(window.projectId), model) { showPlugins = false }
                }
            }
        }
        return
    }
    if (session != null) {
        TerminalContent(session, Modifier.fillMaxSize().background(OrionColors.surface1))
        return
    }
    val shell by store.state.collectAsStateWithLifecycle()
    val signIn by model.signIn.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf<Agent?>(null) }
    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
    LaunchedEffect(picker, setup) { model.refreshProviderReadiness() }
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Accounts come first: that is what Settings and the store open this page for.
        item {
            Pane {
                Agent.entries.forEachIndexed { i, provider ->
                    val state = readiness.getValue(provider)
                    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).clickable(role = Role.Button) { setup = provider }
                        .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ChatAgentBadge(provider, 34.dp)
                        Column(Modifier.weight(1f)) {
                            Text(provider.label.removeSuffix(" CLI"), style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                            Text(state.label, style = OrionType.secondary.copy(fontSize = 13.sp),
                                color = if (state.saved == true) OrionColors.finished else OrionColors.secondaryLabel)
                        }
                        if (state.saved == false) PillButton("Sign in", { setup = provider }, style = PillStyle.Tinted)
                        else Icon(OrionIcons.ChevronRight, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
                    }
                    if (i < Agent.entries.lastIndex) RowDivider(60)
                }
            }
        }
        if (sessions.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sessions", style = OrionType.rowTitle.copy(fontSize = 18.sp), color = OrionColors.label)
                    Text(counts, style = OrionType.secondary)
                }
                PillButton("New session", { picker = true }, style = PillStyle.Tinted)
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
                                (Agent.entries.firstOrNull { it.name == provider })?.let { ChatAgentBadge(it, 34.dp) }
                                    ?: IconTile { Icon(OrionIcons.AgentOrion, null, Modifier.size(18.dp), tint = OrionColors.label) }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val name = shell.windows.firstOrNull { it.id == job.windowId }?.displayTitle ?: job.title
                                        Text(name, Modifier.weight(1f, fill = false), style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(job.age(), style = OrionType.secondary, maxLines = 1)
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
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clickable(role = Role.Button) { picker = false; model.agent(provider, origin = origin) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ChatAgentBadge(provider, 38.dp)
                    Column(Modifier.weight(1f)) {
                        Text(provider.label.removeSuffix(" CLI"), style = OrionType.rowTitle.copy(fontSize = 15.5.sp), color = OrionColors.label)
                        Text(readiness.getValue(provider).label,
                            style = OrionType.secondary.copy(fontSize = 12.5.sp,
                                color = if (readiness.getValue(provider).saved == true) OrionColors.finished else OrionColors.secondaryLabel))
                    }
                    PillButton(if (readiness.getValue(provider).saved == true) "Account" else "Set up", { picker = false; setup = provider },
                        style = if (readiness.getValue(provider).saved == true) PillStyle.Neutral else PillStyle.Tinted)
                }
                    if (i < Agent.entries.lastIndex) RowDivider(68)
                }
            }
            PillButton("Run a custom command", { picker = false; custom = true }, Modifier.fillMaxWidth())
        }
    }
    setup?.let { provider -> AgentSetupSheet(provider, model, readiness.getValue(provider)) { setup = null } }
    if (LocalWindowActive.current) signIn?.let { state -> AgentSignInSheet(state, model) }
    if (custom) TextPrompt("Custom agent command", "Command", "Run", { custom = false }, code = true) {
        custom = false
        model.customAgent(it, origin = origin)
    }
}

/** Installation and sign-in are done by the provider's own CLI. Orion never sees the password. */
@Composable
internal fun AgentSetupSheet(
    provider: Agent, model: WorkspaceViewModel, readiness: ProviderReadiness,
    beginAction: (() -> Boolean)? = null, newChat: (() -> Unit)? = null, dismiss: () -> Unit,
) {
    fun proceed(action: () -> Unit) {
        if (beginAction == null) dismiss() else if (!beginAction()) return
        action()
    }
    val origin = LocalActionWindow.current
    val workspace by model.state.collectAsStateWithLifecycle()
    val step = workspace.startup.agent(provider)
    OrionSheet("Set up ${provider.label}", dismiss, showTitle = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ChatAgentBadge(provider, 60.dp)
            Text("Set up ${provider.label}", style = OrionType.largeTitle)
            Text("Orion prepares ${provider.label} automatically. You can connect your provider account here.",
                style = OrionType.secondary.copy(fontSize = 15.sp))
            Pane(color = OrionColors.surface2) {
                val installed = workspace.ready && step.phase == SetupPhase.Ready
                val status = when {
                    !workspace.ready -> if (workspace.setupFailed) "Ubuntu unavailable" else "Preparing Ubuntu"
                    installed -> "Installed"
                    else -> step.phase.label
                }
                SetupStep(1, status, if (workspace.ready) step.detail else workspace.setup) {
                    if (installed) {
                        PillButton("Update", { proceed { model.installAgent(provider, origin = origin) } })
                    } else if (!workspace.startup.running) {
                        PillButton("Retry setup", model::prepare, style = PillStyle.Primary)
                    }
                }
                RowDivider(56)
                if (!installed) SetupStep(2, "Sign in", "Available after the tool is ready.") {}
                else if (readiness == ProviderReadiness.SigningIn || readiness == ProviderReadiness.Checking)
                    SetupStep(2, readiness.label, "Waiting for account status.") {}
                else if (readiness.saved == true) SetupStep(2, "Saved sign-in", "${provider.label} has a saved sign-in in Orion's Linux home.") {
                    Column(horizontalAlignment = Alignment.End) {
                        PillButton(if (newChat == null || provider == Agent.Claude) "Start" else "New chat", {
                            if (newChat != null && provider != Agent.Claude) newChat() else proceed { model.agent(provider, origin = origin) }
                        }, style = PillStyle.Primary)
                        PillButton("Sign in again", { proceed { model.startSignIn(provider, origin) } }, style = PillStyle.Plain)
                    }
                } else SetupStep(2, "Sign in", if (provider.signInPlan().kind == SignInKind.Interactive)
                    "Sign in through the provider’s terminal and your Android browser."
                    else "Approve in your browser with a one-time code.") {
                    PillButton("Sign in", { proceed { model.startSignIn(provider, origin) } }, style = PillStyle.Primary)
                }
            }
            PillButton("Provider documentation", { model.openDocs(provider.documentation) }, style = PillStyle.Plain)
        }
    }
}

@Composable
private fun SetupStep(number: Int, title: String, detail: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(OrionColors.accentFill), contentAlignment = Alignment.Center) {
            Text("$number", style = OrionType.rowTitle, color = OrionColors.onAccent)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
            Text(detail, style = OrionType.secondary.copy(fontSize = 13.5.sp))
        }
        action()
    }
}


@Composable
internal fun AgentSignInSheet(state: SignInState, model: WorkspaceViewModel) {
    val origin = LocalActionWindow.current
    val context = LocalContext.current
    var pasted by remember(state.attempt) { mutableStateOf("") }
    var feedback by remember(state.attempt) { mutableStateOf("") }
    fun copy(label: String, value: String, confirmation: String) {
        val clip = ClipData.newPlainText(label, value).apply {
            description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        feedback = try {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            confirmation
        } catch (_: SecurityException) {
            "Android couldn't copy this item."
        }
    }
    val open: () -> Unit = {
        feedback = if (model.openSignInPage(state.attempt)) "Finish signing in in your browser, then return to Orion."
        else "Couldn't open the browser. Copy the link and open it manually."
    }
    OrionSheet("Sign in to ${state.agent.label}", { model.cancelSignIn() }, showTitle = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PillButton(if (state.phase == SignInPhase.SignedIn) "Done" else "Cancel", model::cancelSignIn,
                Modifier.align(Alignment.Start), style = PillStyle.Plain)
            ChatAgentBadge(state.agent, 52.dp)
            Text(if (state.phase == SignInPhase.SignedIn) "Signed in to ${state.agent.label}" else "Sign in to ${state.agent.label}",
                style = OrionType.largeTitle, textAlign = TextAlign.Center)
            when (state.phase) {
                SignInPhase.Starting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrionActivitySpinner(size = 16.dp, color = OrionColors.accentText)
                    Text("Requesting a sign-in link…", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = OrionType.secondary)
                }
                SignInPhase.SignedIn -> BigButton("Start ${state.agent.label}", { model.cancelSignIn(); model.agent(state.agent, origin = origin) },
                    Modifier.fillMaxWidth(), primary = true)
                SignInPhase.Failed -> {
                    Text(state.message, style = OrionType.secondary, textAlign = TextAlign.Center)
                    BigButton("Try again", { model.startSignIn(state.agent, origin) }, Modifier.fillMaxWidth(), primary = true)
                }
                SignInPhase.Waiting -> state.url?.let { url ->
                    val usesDeviceCode = state.agent.signInPlan().kind == SignInKind.DeviceCode
                    val pasteCode = state.agent.signInPlan().kind == SignInKind.PasteCode
                    Text(when {
                        pasteCode -> "Open the page, approve sign-in, then paste the code it shows."
                        usesDeviceCode -> "Open the page and enter or confirm your one-time code."
                        else -> "Finish signing in in your browser, then return to Orion."
                    }, style = OrionType.secondary, textAlign = TextAlign.Center)
                    Pane(color = OrionColors.surface2) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Sign-in link", style = OrionType.rowTitle)
                            Text(url.substringBefore('?').substringBefore('#'),
                                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(vertical = 5.dp),
                                style = OrionType.code.copy(color = OrionColors.accentText))
                            PillButton("Copy link", { copy("Sign-in link", url, "Sign-in link copied.") }, style = PillStyle.Tinted)
                            if (usesDeviceCode) state.code?.let { code ->
                                Text("One-time code", style = OrionType.rowTitle)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(code, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold))
                                    PillButton("Copy code", { copy("One-time sign-in code", code, "Code copied.") }, style = PillStyle.Tinted)
                                }
                            }
                        }
                    }
                    val codeToCopy = state.code?.takeIf { usesDeviceCode }
                    BigButton(if (codeToCopy == null) "Open sign-in page" else "Copy code and open page", {
                        codeToCopy?.let { copy("One-time sign-in code", it, "Code copied.") }
                        open()
                    }, Modifier.fillMaxWidth(), primary = true)
                    if (pasteCode) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OrionField(pasted, { pasted = it }, "Paste code", Modifier.weight(1f), mono = true, keyboard = CodeKeyboard,
                                fill = OrionColors.surface1)
                            PillButton("Send", {
                                if (model.submitSignInCode(pasted)) { pasted = ""; feedback = "Code sent. Waiting for confirmation." }
                            }, style = PillStyle.Primary, enabled = pasted.isNotBlank())
                        }
                    }
                    if (feedback.isNotBlank()) {
                        Text(feedback, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = OrionType.secondary,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
