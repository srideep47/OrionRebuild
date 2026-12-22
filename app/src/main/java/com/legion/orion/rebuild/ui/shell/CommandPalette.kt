package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Something the command field can do. The best match sits next to the thumb, right above the text. */
@Immutable
internal class Command(
    val key: String,
    val title: String,
    val detail: String,
    val icon: ImageVector? = null,
    val app: OsApp? = null,
    val space: Space? = null,
    val mono: Boolean = false,
    val run: () -> Unit,
)

/** Lower is better; null does not match. Prefix, word start, substring, then letters in order. */
internal fun matchRank(needle: String, text: String): Int? {
    if (needle.isEmpty()) return 0
    val at = text.indexOf(needle, ignoreCase = true)
    if (at == 0) return if (text.length == needle.length) 0 else 1
    if (at > 0) return if (!text[at - 1].isLetterOrDigit()) 2 else 3
    if (needle.length < 2) return null
    var from = 0
    for (c in needle) {
        if (c.isWhitespace()) continue
        from = text.indexOf(c, from, ignoreCase = true) + 1
        if (from == 0) return null
    }
    return 5
}

private val skippedFolders = setOf("node_modules", "build", "target", "dist", "__pycache__", "venv")

/** Bounded walk of one project. Hidden, generated and dependency folders are skipped. */
internal fun projectFiles(root: File, limit: Int = 4000): List<String> {
    val found = ArrayList<String>()
    val queue = ArrayDeque<Pair<File, String>>().apply { add(root to "") }
    var visited = 0
    while (queue.isNotEmpty() && found.size < limit && visited < 1500) {
        val (dir, prefix) = queue.removeFirst()
        visited++
        dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
            if (file.name.startsWith(".")) return@forEach
            val path = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) return@forEach
            if (file.isDirectory) { if (file.name !in skippedFolders) queue.add(file to path) }
            else if (found.size < limit) found += path
        }
    }
    return found
}

@Composable
internal fun CommandPalette(
    space: Space?,
    spaces: List<Space>,
    windows: List<ShellWindow>,
    apps: List<OsApp>,
    folders: () -> List<String>,
    windowName: (ShellWindow) -> String,
    canRun: Boolean,
    hasDraft: Boolean,
    focus: (ShellWindow) -> Unit,
    openApp: (OsApp) -> Unit,
    openSpace: (Space) -> Unit,
    openFolder: (String) -> Unit,
    openFile: (Space, String) -> Unit,
    runCommand: (Space, String) -> Unit,
    newSpace: () -> Unit,
    ask: (String) -> Unit,
    dismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val requester = remember { FocusRequester() }
    val shown = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, OrionMotion.enter(180)) }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { if (windowFocused) runCatching { requester.requestFocus() } }

    val driveFolders by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { runCatching(folders).getOrDefault(emptyList()) }
    }
    var files by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(space?.id) {
        val root = space?.takeIf { it.id != com.legion.orion.rebuild.workspace.DRIVE_ID }?.root
        files = withContext(Dispatchers.IO) { runCatching { root?.let { projectFiles(it) } }.getOrNull().orEmpty() }
    }
    val trimmed = query.trim()
    val shell = query.startsWith(">")
    val line = query.removePrefix(">").trim()
    // Files are matched off the main thread; a large project never delays a keystroke.
    var fileMatches by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(trimmed, files) {
        if (shell || trimmed.length < 2) { fileMatches = emptyList(); return@LaunchedEffect }
        delay(60)
        fileMatches = withContext(Dispatchers.Default) {
            files.mapNotNull { path -> matchRank(trimmed, path.substringAfterLast('/'))?.let { it to path } }
                .sortedWith(compareBy({ it.first }, { it.second.length })).take(6).map { it.second }
        }
    }

    val commands = remember(query, windows, spaces, apps, driveFolders, fileMatches, space, canRun, hasDraft) {
        buildList {
            if (shell) {
                val targets = listOfNotNull(space) + spaces.filter { it.id != space?.id }.take(4)
                if (line.isNotEmpty() && canRun) targets.forEach { target ->
                    add(Command("run:" + target.id, line, "Run in ${target.name}", icon = OrionIcons.Terminal, space = null, mono = true) { runCommand(target, line) })
                }
                return@buildList
            }
            if (trimmed.isEmpty()) {
                windows.take(6).forEach { add(Command("w:" + it.id, windowName(it), spaces.nameFor(it), app = appFor(it)) { focus(it) }) }
                add(Command("new", "New project", "Start a space, or clone one from Git", icon = OrionIcons.Add, run = newSpace))
                add(Command("ask", if (hasDraft) "Continue your Ask Orion draft" else "Ask Orion", "Describe what you want done", icon = OrionIcons.AgentOrion) { ask("") })
                return@buildList
            }
            val ranked = ArrayList<Pair<Int, Command>>()
            windows.forEach { w ->
                val name = windowName(w)
                val rank = listOfNotNull(matchRank(trimmed, name), matchRank(trimmed, spaces.nameFor(w))?.plus(1),
                    w.ui["url"]?.takeIf { it.contains(trimmed, true) }?.let { 3 }).minOrNull()
                if (rank != null) ranked += rank * 10 to Command("w:" + w.id, name, "Open window in " + spaces.nameFor(w), app = appFor(w)) { focus(w) }
            }
            apps.forEach { app ->
                matchRank(trimmed, app.label)?.let { ranked += it * 10 + 1 to Command("a:" + app.id, app.label, "App", app = app) { openApp(app) } }
            }
            spaces.forEach { s ->
                matchRank(trimmed, s.name)?.let { ranked += it * 10 + 2 to Command("s:" + s.id, s.name, "Space  " + s.path, space = s) { openSpace(s) } }
            }
            fileMatches.forEach { path ->
                val rank = matchRank(trimmed, path.substringAfterLast('/')) ?: 5
                if (space != null) ranked += rank * 10 + 3 to Command("f:$path", path.substringAfterLast('/'), path, icon = OrionIcons.EditorWindow, mono = true) { openFile(space, path) }
            }
            val known = spaces.mapTo(mutableSetOf()) { it.path.removePrefix("~/") }
            driveFolders.filterNot { it in known }.forEach { rel ->
                matchRank(trimmed, rel.substringAfterLast('/'))?.let {
                    ranked += it * 10 + 4 to Command("d:$rel", rel.substringAfterLast('/'), "~/$rel", icon = OrionIcons.Folder) { openFolder(rel) }
                }
            }
            addAll(ranked.sortedBy { it.first }.take(12).map { it.second })
            add(Command("ask", if (hasDraft) "Continue your Ask Orion draft" else "Ask Orion “$trimmed”",
                if (hasDraft) "Your existing text is kept" else "You review it before it runs", icon = OrionIcons.AgentOrion) { ask(trimmed) })
        }
    }
    var chosen by remember(query) { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(commands.firstOrNull()?.key, chosen) { if (commands.isNotEmpty()) list.scrollToItem(chosen.coerceIn(commands.indices)) }

    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.behindBars(OrionColors.bg.copy(alpha = .82f))
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = dismiss)
            .semantics { contentDescription = "Close search" })
        Column(
            Modifier.align(Alignment.BottomCenter).imePadding().widthIn(max = 720.dp).fillMaxWidth()
                .graphicsLayer { translationY = (1f - shown.value) * 36.dp.toPx(); alpha = shown.value }
                .background(OrionColors.surface1, OrionShapes.sheet).padding(top = 8.dp),
        ) {
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 470.dp).padding(horizontal = 8.dp), state = list, reverseLayout = true) {
                itemsIndexed(commands, key = { _, it -> it.key }) { index, command -> CommandRow(command, index == chosen) }
                if (shell && commands.isEmpty()) item {
                    Text(when {
                        !canRun -> "Linux is still getting ready."
                        spaces.isEmpty() -> "Create a project first, then run commands in it."
                        else -> "Type a command to run in ${space?.name ?: spaces.first().name}."
                    }, Modifier.padding(16.dp), style = OrionType.secondary)
                }
            }
            Row(Modifier.fillMaxWidth().padding(10.dp).height(48.dp).clip(OrionShapes.control).background(OrionColors.surface2).padding(start = 13.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (shell) OrionIcons.Terminal else OrionIcons.Search, null, Modifier.size(18.dp), tint = if (shell) OrionColors.accentText else OrionColors.secondaryLabel)
                BasicTextField(query, { query = it }, Modifier.weight(1f).focusRequester(requester).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        // The list grows upward, so Up moves away from the text.
                        Key.DirectionUp -> { chosen = (chosen + 1).coerceAtMost((commands.size - 1).coerceAtLeast(0)); true }
                        Key.DirectionDown -> { chosen = (chosen - 1).coerceAtLeast(0); true }
                        Key.Escape -> { dismiss(); true }
                        else -> false
                    }
                }.semantics { contentDescription = "Search or run anything" },
                    singleLine = true,
                    textStyle = (if (shell) OrionType.code.copy(fontSize = 15.sp) else OrionType.body.copy(fontSize = 16.sp)).copy(color = OrionColors.label),
                    cursorBrush = SolidColor(OrionColors.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions { commands.getOrNull(chosen)?.run?.invoke() },
                    decorationBox = { input ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("Windows, apps, files, or > command", style = OrionType.body.copy(fontSize = 15.sp),
                                color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    })
                if (query.isEmpty()) Box(Modifier.size(40.dp).clip(OrionShapes.control).clickable(role = Role.Button) { query = ">" }, contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.Terminal, "Run a command", Modifier.size(19.dp), tint = OrionColors.label)
                } else Box(Modifier.size(40.dp).clip(OrionShapes.control).clickable(role = Role.Button) { query = "" }, contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.ClearCircle, "Clear", Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
                }
            }
        }
    }
}

private fun List<Space>.nameFor(window: ShellWindow) = firstOrNull { it.id == window.spaceId }?.name ?: "Orion drive"

@Composable
private fun CommandRow(command: Command, chosen: Boolean) {
    Row(Modifier.fillMaxWidth().clip(OrionShapes.control).background(if (chosen) OrionColors.surface2 else OrionColors.surface1)
        .clickable(role = Role.Button, onClick = command.run).heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            command.app != null -> AppGlyph(command.app, 32.dp)
            command.space != null -> SpaceTile(command.space, 32.dp)
            else -> Box(Modifier.size(32.dp).background(OrionColors.surface3, androidx.compose.foundation.shape.RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                command.icon?.let { Icon(it, null, Modifier.size(16.dp), tint = OrionColors.label) }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(command.title, style = if (command.mono) OrionType.code.copy(fontSize = 14.sp) else OrionType.body.copy(fontSize = 15.sp),
                color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(command.detail, style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (chosen) Icon(OrionIcons.ReturnKey, null, Modifier.size(15.dp), tint = OrionColors.secondaryLabel)
    }
}
