package com.legion.orion.rebuild.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * iPadOS-style Recent Apps switcher with real-time lightweight live previews inside each card,
 * responsive scaling across phones, foldables, and tablets, and swipe-up-to-close gestures.
 */
@Composable
internal fun ShellOverview(
    shell: ShellState,
    projects: List<Project>,
    sessions: Map<String, ProjectState> = emptyMap(),
    chatForWindow: (String) -> NativeAgentChat? = { null },
    focusSearch: Boolean,
    open: (ShellWindow) -> Unit,
    menu: (ShellWindow) -> Unit,
    closeWindow: (ShellWindow) -> Unit,
    closeMany: (Set<String>) -> Unit,
    launch: () -> Unit,
    done: () -> Unit,
    readJobLog: (ShellJob) -> String,
    initialFilter: String = "All",
    onCustomize: () -> Unit = {},
    onReturn: (() -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxSize().behindBars(OrionColors.bg)) {
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(focusSearch) }
    var filter by rememberSaveable(initialFilter) { mutableStateOf(initialFilter) }
    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusSearch, searchOpen) {
        if (focusSearch || searchOpen) runCatching { focus.requestFocus() }
    }

    val linked = remember(shell.jobs) { shell.jobs.groupBy { it.windowId } }
    // Stage dismissals instead of tearing down editors, approvals or unsent drafts immediately.
    // An interrupted overview (e.g. rotation) safely cancels outstanding dismissals.
    var dismissals by remember { mutableStateOf(emptySet<String>()) }
    fun commitDismissals() {
        if (dismissals.isEmpty()) return
        val pending = shell.windows.filter { it.open && it.id in dismissals }
        dismissals = emptySet()
        if (pending.size == 1) closeWindow(pending.single())
        else if (pending.isNotEmpty()) closeMany(pending.mapTo(mutableSetOf()) { it.id })
    }
    val latestCommit by rememberUpdatedState { commitDismissals() }
    LaunchedEffect(dismissals) {
        if (dismissals.isNotEmpty()) {
            onCustomize()
            delay(6000)
            latestCommit()
        }
    }
    val candidates = remember(shell.windows, linked, dismissals) {
        shell.windows.filter { it.id !in dismissals && (it.open || linked[it.id].orEmpty().any { j -> j.active }) }
    }
    LaunchedEffect(candidates) {
        val validIds = candidates.mapTo(mutableSetOf()) { it.id }
        selectedIds = selectedIds intersect validIds
        if (candidates.isEmpty()) selectMode = false
    }

    LaunchedEffect(searchOpen, selectMode, filter) {
        if (searchOpen || selectMode || filter != "All") onCustomize()
    }
    val needle = query.trim()
    val currentLogReader by rememberUpdatedState(readJobLog)
    var logMatches by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(needle, if (needle.isEmpty()) null else shell.jobs) {
        logMatches = emptySet()
        if (needle.isNotEmpty()) {
            delay(200)
            logMatches = withContext(Dispatchers.IO) {
                shell.jobs.filter { currentLogReader(it).contains(needle, ignoreCase = true) }.map { it.windowId }.toSet()
            }
        }
    }

    fun providerLabel(w: ShellWindow): String = when {
        w.type == WindowType.Agent -> w.ui["provider"] ?: w.type.label
        w.type == WindowType.Browser || w.type == WindowType.Preview -> "Browser"
        else -> w.type.label
    }

    fun matches(w: ShellWindow, f: String) = when (f) {
        "All" -> true
        "Needs you" -> linked[w.id].orEmpty().any { it.unresolved }
        "Running" -> linked[w.id].orEmpty().any { it.active }
        else -> providerLabel(w) == f || w.type.label == f
    }

    val selected = remember(candidates, filter, needle, logMatches, linked, projects) {
        candidates.filter { w ->
            matches(w, filter) && (needle.isEmpty() || w.id in logMatches ||
                sequenceOf(w.title, w.displayTitle, w.type.label, providerLabel(w), projects.nameOf(w.projectId))
                    .plus(sequenceOf("path", "document", "directory", "url", "provider").mapNotNull(w.ui::get))
                    .plus(linked[w.id].orEmpty().asSequence().flatMap { sequenceOf(it.title, it.summary) })
                    .any { it.contains(needle, true) })
        }
    }

    val wide = maxWidth >= 600.dp
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val columns = if (wide) GridCells.Adaptive(230.dp) else GridCells.Fixed(if (maxWidth < 336.dp * scale) 1 else 2)
    val cardHeight = (if (wide) 190.dp else if (candidates.size >= 12) 176.dp else 210.dp) * scale
    // Groups follow recent use, like the windows inside them.
    // A phone has no room for a heading per project, so there the newest window simply comes first.
    val grouped = wide && candidates.size > 8
    val groups = remember(selected, grouped) { if (grouped) selected.groupBy { it.spaceId }.toList() else listOf<Pair<String?, List<ShellWindow>>>(null to selected) }
    val runningCount = candidates.count { w -> linked[w.id].orEmpty().any { it.active } }
    val needsCount = candidates.count { w -> linked[w.id].orEmpty().any { it.unresolved } }

    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (selected.isEmpty()) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (candidates.isEmpty()) "No open windows" else "No matching windows", style = OrionType.rowTitle.copy(fontSize = 16.sp))
                if (needle.isNotEmpty() || filter != "All") PillButton("Show all", { query = ""; filter = "All" }, style = PillStyle.Tinted)
                else PillButton("Open something", launch, style = PillStyle.Primary)
            } else LazyVerticalGrid(columns, Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                groups.forEach { (id, windows) ->
                    if (grouped) item("space:$id", span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(10.dp).background(projects.tileColor(id), CircleShape))
                            Text(if (id == com.legion.orion.rebuild.workspace.DRIVE_ID) "Orion drive" else projects.nameOf(id), Modifier.weight(1f),
                                style = OrionType.rowTitle.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (selectMode) PillButton("Select all", { selectedIds = selectedIds + windows.map { it.id } }, style = PillStyle.Plain)
                        }
                    }
                    items(windows, key = { it.id }) { window ->
                        WindowPreviewCard(
                            window = window,
                            projectName = projects.nameOf(window.projectId),
                            place = if (grouped || window.projectId == null || window.projectId == com.legion.orion.rebuild.workspace.DRIVE_ID) null else projects.nameOf(window.projectId),
                            job = remember(window, shell.jobs) { shell.jobFor(window) },
                            projectState = sessions[window.id],
                            chat = chatForWindow(window.id),
                            selectMode = selectMode,
                            selected = window.id in selectedIds,
                            modifier = Modifier.fillMaxWidth().height(cardHeight),
                            onOpen = {
                                if (selectMode) selectedIds = if (window.id in selectedIds) selectedIds - window.id else selectedIds + window.id
                                else { commitDismissals(); open(window) }
                            },
                            onLongClick = { if (selectMode) menu(window) else { selectMode = true; selectedIds = setOf(window.id) } },
                            onClose = { if (window.open) dismissals = dismissals + window.id },
                        )
                    }
                }
            }
        }
        if (dismissals.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (dismissals.size == 1) "Closed 1 window" else "Closed ${dismissals.size} windows", Modifier.weight(1f), style = OrionType.secondary)
            PillButton("Undo", { dismissals = emptySet() }, style = PillStyle.Tinted)
        }
        // Filters appear only when they would separate something.
        if (!selectMode && (filter != "All" || needsCount > 0 || (runningCount > 0 && candidates.size > 6)))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DockFilterChip("All", filter == "All") { filter = "All" }
                if (needsCount > 0 || filter == "Needs you") DockFilterChip("Needs you $needsCount", filter == "Needs you", OrionColors.needsYou) { filter = "Needs you" }
                if (runningCount > 0 || filter == "Running") DockFilterChip("Running $runningCount", filter == "Running", OrionColors.accent) { filter = "Running" }
                if (filter !in listOf("All", "Needs you", "Running")) DockFilterChip(filter, true) { filter = "All" }
            }
        Row(Modifier.fillMaxWidth().background(OrionColors.surface1).height(SessionBarHeight).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selectMode) {
                Text(if (selectedIds.size == 1) "1 selected" else "${selectedIds.size} selected", Modifier.weight(1f).padding(start = 6.dp), style = OrionType.rowTitle)
                if (!grouped && selectedIds.size < selected.size) PillButton("All", { selectedIds = selected.mapTo(mutableSetOf()) { it.id } })
                PillButton("Cancel", { selectMode = false; selectedIds = emptySet() })
                PillButton("Close", {
                    dismissals = dismissals + selectedIds
                    selectedIds = emptySet()
                    selectMode = false
                }, style = PillStyle.Destructive, enabled = selectedIds.isNotEmpty())
            } else {
                SearchBox(query, { query = it; if (it.isNotEmpty()) onCustomize() }, "Find in ${candidates.size} windows", Modifier.weight(1f).focusRequester(focus))
                PillButton("Done", { commitDismissals(); done() }, style = PillStyle.Primary)
            }
        }
    }
}

@Composable
private fun DockFilterChip(
    label: String,
    active: Boolean,
    dotColor: Color? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) OrionColors.accentFill else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = active }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dotColor != null) Box(Modifier.size(6.dp).background(dotColor, CircleShape))
        Text(
            label,
            style = OrionType.secondary.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            color = if (active) OrionColors.onAccent else OrionColors.label,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WindowPreviewCard(
    window: ShellWindow,
    projectName: String,
    place: String?,
    job: ShellJob?,
    projectState: ProjectState?,
    chat: NativeAgentChat?,
    selectMode: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onClose: () -> Unit,
) {
    val app = remember(window.id, window.type, window.ui) { appFor(window) }
    val swipeOffsetY = remember(window.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(LocalDensity.current) { 78.dp.toPx() }
    val currentClose by rememberUpdatedState(onClose)
    // Vertical swipes on the preview scroll the grid. Dismiss only from the title bar.
    val headerGesture = Modifier
            .pointerInput(window.id, selectMode) {
                if (selectMode) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (-swipeOffsetY.value >= dismissThresholdPx) {
                                swipeOffsetY.animateTo(-dismissThresholdPx * 2.2f, tween(140))
                                currentClose()
                            } else {
                                swipeOffsetY.animateTo(0f, tween(180))
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch { swipeOffsetY.animateTo(0f, tween(180)) }
                    },
                ) { change, dragAmount ->
                    if (dragAmount < 0f || swipeOffsetY.value < 0f) {
                        change.consume()
                        scope.launch {
                            swipeOffsetY.snapTo((swipeOffsetY.value + dragAmount).coerceAtMost(0f))
                        }
                    }
                }
            }


    Column(
        modifier
            .graphicsLayer {
                translationY = swipeOffsetY.value
                alpha = 1f - ((-translationY / dismissThresholdPx).coerceIn(0f, 1f) * 0.55f)
            }
            .clip(OrionShapes.card)
            .background(OrionColors.surface1)
            .then(if (selected) Modifier.border(2.dp, OrionColors.accent, OrionShapes.card) else Modifier),
    ) {
        Row(
            headerGesture.fillMaxWidth().heightIn(min = 42.dp).padding(start = 10.dp, end = 2.dp)
                .combinedClickable(onClick = onOpen, onLongClick = onLongClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppGlyph(app, 20.dp)
            val cardName = when {
                window.ui.containsKey(LINUX_APP_ID) -> window.displayTitle
                window.type == WindowType.Agent && window.displayTitle == window.title -> window.title.replace(" · " + projectName, "")
                window.type == WindowType.Files -> window.title
                else -> window.displayTitle
            }
            Column(Modifier.weight(1f)) {
                Text(cardName, style = OrionType.rowTitle.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 16.sp),
                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (place != null) Text(place, style = OrionType.secondary.copy(fontSize = 11.sp, lineHeight = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (job != null && job.active) {
                StatusGlyph(job.state, size = 12.dp)
            }
            if (selectMode) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (selected) OrionColors.accent else Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Icon(OrionIcons.Check, null, Modifier.size(12.dp), tint = OrionColors.onAccent)
                }
            } else {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = "Close ${window.displayTitle}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OrionIcons.Xmark, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = onLongClick),
        ) {
            LiveWindowPreview(
                window = window,
                projectName = projectName,
                job = job,
                projectState = projectState,
                chat = chat,
            )
        }
    }
}

/**
 * Renders a miniature preview of the live window state
 * (streaming Agent text, live Terminal output, active Editor buffer, Git status, Build log, etc.)
 * without inflating extra WebViews or Terminal AndroidViews.
 */
@Composable
private fun LiveWindowPreview(
    window: ShellWindow,
    projectName: String,
    job: ShellJob?,
    projectState: ProjectState?,
    chat: NativeAgentChat?,
) {
    Column(
        Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The group already names the space; only a state worth knowing gets a line.
        if (job != null && (job.active || job.unresolved)) Text(job.state.label,
            style = OrionType.secondary.copy(fontSize = 11.sp),
            color = when (job.state) {
                OrionJobState.NeedsYou -> OrionColors.needsYouText
                OrionJobState.Failed -> OrionColors.failedText
                OrionJobState.Running -> OrionColors.accentText
                else -> OrionColors.secondaryLabel
            }, maxLines = 1)

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(OrionColors.bg),
        ) {
            val shot = WindowShots[window.id]
            val working = chat != null && remember(chat) { chat.state.map { it.working }.distinctUntilChanged() }.collectAsState(false).value
            // What it really looked like. Work that goes on out of sight still shows its latest words.
            if (shot != null && !working) androidx.compose.foundation.Image(shot, null, Modifier.fillMaxSize(),
                alignment = Alignment.TopCenter, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Box(Modifier.fillMaxSize().padding(8.dp)) { when (window.type) {
                WindowType.Agent -> LiveAgentPreview(chat, job, projectState, window)
                WindowType.Terminal -> LiveTerminalPreview(projectState)
                WindowType.Editor -> LiveEditorPreview(window, projectState)
                WindowType.Git -> LiveGitPreview(projectState)
                WindowType.Files -> LiveFilesPreview(projectState, window)
                WindowType.Build -> LiveBuildPreview(projectState, job)
                WindowType.Browser, WindowType.Preview -> LiveBrowserPreview(window)
                WindowType.Settings -> Text("Display, accounts, storage and background work",
                    style = OrionType.secondary.copy(fontSize = 11.sp))
                WindowType.TaskManager -> LiveTaskManagerPreview()
                WindowType.Desktop, WindowType.Vm -> LiveLinuxPreview(window, projectState)
                else -> LiveGenericPreview(window, job)
            } }
        }
    }
}

@Composable
private fun LiveAgentPreview(chat: NativeAgentChat?, job: ShellJob?, projectState: ProjectState?, window: ShellWindow) {
    if (chat != null) {
        val frames = remember(chat) { chat.state.presentationFrames() }
        val chatState by frames.collectAsState(remember(chat) { chat.state.replayCache.single() })
        // Put the latest visible result first even when the small card fits one line.
        val tail = remember(chatState.items) {
            chatState.items.asReversed().asSequence().filter {
                when (it) {
                    is AgentText -> !it.thought && it.text.isNotBlank()
                    is UserMessage -> !it.queued
                    is ToolItem -> true
                    else -> false
                }
            }.take(2).toList()
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (chatState.working) {
                Text("● Working…", style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.accentText)
            }
            if (tail.isEmpty()) {
                Text(
                    "Ready · ${chatState.agent.label}",
                    style = OrionType.secondary.copy(fontSize = 11.sp),
                    color = OrionColors.secondaryLabel,
                )
            } else {
                tail.forEach { item ->
                    when (item) {
                        is UserMessage -> Text(
                            "You: ${item.text.take(180)}",
                            style = OrionType.secondary.copy(fontSize = 10.sp),
                            color = OrionColors.accentText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        is AgentText -> Text(
                            item.text.take(260).replace("**", "").replace("`", ""),
                            style = OrionType.secondary.copy(fontSize = 10.sp),
                            color = OrionColors.label,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        is ToolItem -> Text(
                            "⚙ ${item.title} (${item.status})",
                            style = OrionType.code.copy(fontSize = 9.sp),
                            color = OrionColors.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        else -> Unit
                    }
                }
            }
        }
    } else if (projectState?.agent != null) {
        LiveTerminalLines(projectState.agent, "Agent terminal active")
    } else {
        Text(
            job?.summary?.takeIf { it.isNotBlank() } ?: when {
                window.projectId == null -> "Choose a workspace"
                window.ui["view"] == "terminal" -> "Open terminal"
                else -> "Open conversation"
            },
            style = OrionType.secondary.copy(fontSize = 11.sp),
            color = OrionColors.secondaryLabel,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveTerminalPreview(projectState: ProjectState?) {
    LiveTerminalLines(projectState?.terminal, "Shell idle")
}

@Composable
private fun LiveTerminalLines(session: com.legion.orion.terminal.TerminalSession?, emptyText: String) {
    if (session == null) {
        Text(emptyText, style = OrionType.code.copy(fontSize = 10.sp), color = OrionColors.secondaryLabel)
        return
    }
    var lines by remember(session) { mutableStateOf(emptyList<String>()) }
    val overlay = LocalOverviewVisible.current
    val showing = overlay == null || overlay.value == "switcher"
    LaunchedEffect(session, showing) {
        if (!showing) return@LaunchedEffect
        var lastSeq = -1L
        while (true) {
            val seq = session.outputSequence()
            if (seq != lastSeq) {
                lastSeq = seq
                lines = session.liveScreenLines(8)
            }
            delay(550L)
        }
    }
    if (lines.isEmpty()) {
        Text("$ ", style = OrionType.code.copy(fontSize = 10.sp), color = OrionColors.finished)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEach { line ->
                Text(
                    line,
                    style = OrionType.code.copy(fontSize = 9.5.sp, lineHeight = 12.sp),
                    color = OrionColors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveEditorPreview(window: ShellWindow, projectState: ProjectState?) {
    val doc = projectState?.document
    val fileName = doc?.relativePath ?: window.ui["document"]?.takeIf { it.isNotBlank() } ?: "No file open"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(fileName.substringAfterLast('/'), style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.accentText, maxLines = 1)
        val preview = doc?.text?.lineSequence()?.take(8)?.joinToString("\n")
        Text(
            preview?.ifBlank { "(Empty file)" } ?: "Tap to open editor",
            style = OrionType.code.copy(fontSize = 9.5.sp, lineHeight = 12.sp),
            color = OrionColors.secondaryLabel,
            maxLines = 7,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A branch header is not a changed file. Never infer clean from an absent snapshot. */
internal data class GitPreview(val label: String, val files: List<String> = emptyList(), val clean: Boolean = false)

internal fun gitPreview(status: String?): GitPreview {
    if (status == null) return GitPreview("Open Git")
    val lines = status.lineSequence().filter { it.isNotBlank() }.take(5).toList()
    if (lines.isEmpty()) return GitPreview("No repository detected")
    if (!lines.first().startsWith("## ")) return GitPreview("Check Git status")
    val files = lines.drop(1)
    return when (files.size) {
        0 -> GitPreview("Working tree clean", clean = true)
        1 -> GitPreview("1 changed file", files)
        4 -> GitPreview("4+ changed files", files)
        else -> GitPreview("${files.size} changed files", files)
    }
}

@Composable
private fun LiveGitPreview(projectState: ProjectState?) {
    val preview = remember(projectState?.gitStatus) { gitPreview(projectState?.gitStatus) }
    val statusLines = preview.files
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            if (projectState?.gitBusy == true) "Reading repository..." else preview.label,
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = when {
                projectState?.gitBusy == true -> OrionColors.secondaryLabel
                preview.clean -> OrionColors.finished
                statusLines.isNotEmpty() -> OrionColors.needsYouText
                else -> OrionColors.secondaryLabel
            },
        )
        statusLines.forEach { line ->
            Text(line, style = OrionType.code.copy(fontSize = 9.5.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LiveFilesPreview(projectState: ProjectState?, window: ShellWindow) {
    val entries = projectState?.entries.orEmpty().take(6)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            "/" + (projectState?.directory ?: window.ui["directory"]).orEmpty().trimStart('/'),
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = OrionColors.accentText,
            maxLines = 1,
        )
        if (entries.isEmpty()) {
            Text(if (projectState == null) "Open folder" else "No items shown", style = OrionType.secondary.copy(fontSize = 10.sp), color = OrionColors.secondaryLabel)
        } else {
            entries.forEach { entry ->
                Text(
                    (if (entry.isDirectory) "📁 " else "📄 ") + entry.name,
                    style = OrionType.secondary.copy(fontSize = 10.sp),
                    color = OrionColors.secondaryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveBuildPreview(projectState: ProjectState?, job: ShellJob?) {
    val logTail = remember(projectState?.buildLog) {
        projectState?.buildLog.orEmpty().lineSequence().filter { it.isNotBlank() }.toList().takeLast(6)
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            if (projectState?.building == true) "● Building…" else job?.state?.label ?: "Build ready",
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = if (projectState?.building == true) OrionColors.accentText else OrionColors.secondaryLabel,
        )
        logTail.forEach { line ->
            Text(line, style = OrionType.code.copy(fontSize = 9.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LiveBrowserPreview(window: ShellWindow) {
    val url = window.ui["url"].orEmpty().ifBlank { "about:blank" }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(OrionColors.surface2).padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(url, style = OrionType.secondary.copy(fontSize = 9.5.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(window.title, style = OrionType.rowTitle.copy(fontSize = 12.sp), color = OrionColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LiveTaskManagerPreview() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Performance Monitor", style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.accentText)
        Text("CPU · Memory · Network · Storage · Power", style = OrionType.secondary.copy(fontSize = 10.sp), color = OrionColors.secondaryLabel, maxLines = 2)
    }
}

@Composable
private fun LiveLinuxPreview(window: ShellWindow, projectState: ProjectState?) {
    val appId = window.ui[LINUX_APP_ID]
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (appId != null) "Linux App · ${window.title}" else "Linux Desktop / VM",
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = OrionColors.accentText,
        )
        Text(
            if (projectState?.graphicalSocket != null) "● Display connected" else "Tap to view session",
            style = OrionType.secondary.copy(fontSize = 10.sp),
            color = OrionColors.secondaryLabel,
        )
    }
}

@Composable
private fun LiveGenericPreview(window: ShellWindow, job: ShellJob?) {
    Text(
        job?.summary?.ifBlank { window.displayTitle } ?: window.displayTitle,
        style = OrionType.secondary.copy(fontSize = 11.sp),
        color = OrionColors.secondaryLabel,
        maxLines = 5,
        overflow = TextOverflow.Ellipsis,
    )
}
