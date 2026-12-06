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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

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
    onReturn: (() -> Unit)? = null,
) = BoxWithConstraints(
    Modifier
        .fillMaxSize()
        .background(
            Brush.verticalGradient(
                listOf(
                    OrionColors.bg.copy(alpha = 0.86f),
                    OrionColors.bg.copy(alpha = 0.90f),
                ),
            ),
        ),
) {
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
    val candidates = remember(shell.windows, linked) {
        shell.windows.filter { it.open || linked[it.id].orEmpty().any { j -> j.active } }
    }
    LaunchedEffect(candidates) {
        val validIds = candidates.mapTo(mutableSetOf()) { it.id }
        selectedIds = selectedIds intersect validIds
        if (candidates.isEmpty()) selectMode = false
    }

    val needle = query.trim()
    val currentLogReader by rememberUpdatedState(readJobLog)
    var logMatches by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(needle, shell.jobs.map { it.id to it.updatedAt }) {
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
        "Needs you" -> linked[w.id].orEmpty().any { it.state == OrionJobState.NeedsYou }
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

    val containerWidth = maxWidth
    val containerHeight = maxHeight
    val isWideTablet = containerWidth >= 600.dp
    val wideRows = if (containerHeight < 470.dp) 1 else 2
    val phoneCols = if (containerWidth < 340.dp) 1 else 2

    Column(Modifier.fillMaxSize()) {
        // Minimal translucent top bar (matches iPadOS uncluttered top)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Recent Apps",
                    style = OrionType.sheetTitle.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
                Text(
                    "${candidates.size} open" + if (shell.attention.isNotEmpty()) " · ${shell.attention.size} need you" else "",
                    style = OrionType.secondary.copy(fontSize = 11.sp),
                    color = Color.White.copy(alpha = 0.65f),
                )
            }
            if (searchOpen) {
                Box(Modifier.widthIn(max = 220.dp).weight(1f, fill = false)) {
                    OrionField(query, { query = it }, "Filter windows…", modifier = Modifier.focusRequester(focus), fill = OrionColors.surface2)
                }
            }
            PillButton(
                if (searchOpen) "Hide" else "Search",
                {
                    searchOpen = !searchOpen
                    if (!searchOpen) query = ""
                },
                style = PillStyle.Neutral,
            )
            if (candidates.isNotEmpty()) {
                PillButton(
                    if (selectMode) "Cancel" else "Select",
                    {
                        selectMode = !selectMode
                        if (!selectMode) selectedIds = emptySet()
                    },
                    style = if (selectMode) PillStyle.Tinted else PillStyle.Neutral,
                )
            }
            PillButton("Done", done, style = PillStyle.Primary)
        }

        // Main iPadOS App Switcher Canvas (scaled for every display, no right-side Control Center)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (selected.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (candidates.isEmpty()) "No open apps" else "No matching windows",
                            style = OrionType.rowTitle.copy(fontSize = 16.sp),
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (needle.isNotEmpty() || filter != "All") {
                                PillButton("Show all", { query = ""; filter = "All" }, style = PillStyle.Tinted)
                            }
                            PillButton("New window", launch, style = PillStyle.Primary)
                        }
                    }
                }
            } else if (isWideTablet) {
                val cardWidth = ((containerWidth - 64.dp) / if (containerWidth >= 980.dp) 3.2f else 2.25f).coerceIn(240.dp, 360.dp)
                val cardHeight = ((containerHeight - 150.dp) / wideRows - 16.dp).coerceIn(170.dp, 260.dp)
                LazyHorizontalGrid(
                    rows = GridCells.Fixed(wideRows),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(selected, key = { it.id }) { window ->
                        IpadAppSwitcherCard(
                            window = window,
                            projectName = projects.nameOf(window.projectId),
                            job = shell.jobFor(window),
                            projectState = sessions[window.id],
                            chat = chatForWindow(window.id),
                            selectMode = selectMode,
                            selected = window.id in selectedIds,
                            modifier = Modifier.width(cardWidth).height(cardHeight),
                            onOpen = {
                                if (selectMode) {
                                    selectedIds = if (window.id in selectedIds) selectedIds - window.id else selectedIds + window.id
                                } else {
                                    open(window)
                                }
                            },
                            onLongClick = { menu(window) },
                            onClose = { closeWindow(window) },
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(phoneCols),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(selected, key = { it.id }) { window ->
                        IpadAppSwitcherCard(
                            window = window,
                            projectName = projects.nameOf(window.projectId),
                            job = shell.jobFor(window),
                            projectState = sessions[window.id],
                            chat = chatForWindow(window.id),
                            selectMode = selectMode,
                            selected = window.id in selectedIds,
                            modifier = Modifier.fillMaxWidth().aspectRatio(if (phoneCols == 1) 1.38f else 0.86f),
                            onOpen = {
                                if (selectMode) {
                                    selectedIds = if (window.id in selectedIds) selectedIds - window.id else selectedIds + window.id
                                } else {
                                    open(window)
                                }
                            },
                            onLongClick = { menu(window) },
                            onClose = { closeWindow(window) },
                        )
                    }
                }
            }
        }

        // Bottom floating iPadOS Dock / Filter & Batch Bar
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .widthIn(max = 720.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (selectMode) {
                    PillButton("Select all (${selected.size})", { selectedIds = selected.mapTo(mutableSetOf()) { it.id } })
                    if (selectedIds.isNotEmpty()) {
                        PillButton(
                            "Close ${selectedIds.size}",
                            {
                                closeMany(selectedIds)
                                selectedIds = emptySet()
                                selectMode = false
                            },
                            style = PillStyle.Destructive,
                        )
                    }
                } else {
                    val runningCount = candidates.count { w -> linked[w.id].orEmpty().any { it.active } }
                    val needsCount = candidates.count { w -> linked[w.id].orEmpty().any { it.state == OrionJobState.NeedsYou } }
                    DockFilterChip("All (${candidates.size})", filter == "All") { filter = "All" }
                    if (needsCount > 0) {
                        DockFilterChip("Needs you ($needsCount)", filter == "Needs you", OrionColors.needsYou) { filter = "Needs you" }
                    }
                    DockFilterChip("Running ($runningCount)", filter == "Running") { filter = "Running" }
                    if (onReturn != null && shell.returnPoint != null) {
                        PillButton("↩ Return", onReturn, style = PillStyle.Tinted)
                    }
                    PillButton("+ New", launch, style = PillStyle.Primary)
                }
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
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) Color.White.copy(alpha = 0.24f) else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dotColor != null) Box(Modifier.size(6.dp).background(dotColor, CircleShape))
        Text(
            label,
            style = OrionType.secondary.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            color = Color.White,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IpadAppSwitcherCard(
    window: ShellWindow,
    projectName: String,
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
    val dragProgress = ((-swipeOffsetY.value) / dismissThresholdPx).coerceIn(0f, 1f)

    Column(
        modifier
            .offset { IntOffset(0, swipeOffsetY.value.roundToInt()) }
            .alpha(1f - (dragProgress * 0.55f))
            .pointerInput(window.id, selectMode) {
                if (selectMode) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (-swipeOffsetY.value >= dismissThresholdPx) {
                                swipeOffsetY.animateTo(-dismissThresholdPx * 2.2f, tween(140))
                                onClose()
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
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // iPadOS Card Header ABOVE the card: small app icon + title + close button
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Brush.verticalGradient(listOf(app.top, app.bottom))),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    app.icon != null -> Icon(app.icon, null, Modifier.size(12.dp), tint = app.ink)
                    app.monogram != null -> Text(app.monogram, style = OrionType.secondary.copy(fontSize = 8.sp, fontWeight = FontWeight.Bold), color = app.ink)
                    else -> Icon(window.type.icon(), null, Modifier.size(12.dp), tint = app.ink)
                }
            }
            Text(
                window.displayTitle,
                Modifier.weight(1f),
                style = OrionType.rowTitle.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
                    if (selected) Icon(OrionIcons.Check, null, Modifier.size(12.dp), tint = Color.White)
                }
            } else {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(role = Role.Button, onClick = onClose)
                        .semantics { contentDescription = "Close ${window.displayTitle}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OrionIcons.CloseWindow, null, Modifier.size(12.dp), tint = Color.White)
                }
            }
        }

        // Floating rounded live preview surface
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .shadow(14.dp, RoundedCornerShape(16.dp), clip = false)
                .clip(RoundedCornerShape(16.dp))
                .background(OrionColors.surface1)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) OrionColors.accent else Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                )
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
 * Renders a real-time, zero-overhead Compose miniature preview of the live window state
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
        Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Subtle project/context badge bar inside preview
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                projectName,
                style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium),
                color = OrionColors.secondaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                job?.state?.label ?: window.type.label,
                style = OrionType.secondary.copy(fontSize = 10.sp),
                color = when (job?.state) {
                    OrionJobState.NeedsYou -> OrionColors.needsYouText
                    OrionJobState.Failed -> OrionColors.failedText
                    OrionJobState.Running -> OrionColors.accentText
                    else -> OrionColors.secondaryLabel
                },
                maxLines = 1,
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (window.type == WindowType.Terminal) Color(0xFF141416) else OrionColors.bg)
                .padding(8.dp),
        ) {
            when (window.type) {
                WindowType.Agent -> LiveAgentPreview(chat, job, projectState)
                WindowType.Terminal -> LiveTerminalPreview(projectState)
                WindowType.Editor -> LiveEditorPreview(window, projectState)
                WindowType.Git -> LiveGitPreview(projectState)
                WindowType.Files -> LiveFilesPreview(projectState)
                WindowType.Build -> LiveBuildPreview(projectState, job)
                WindowType.Browser, WindowType.Preview -> LiveBrowserPreview(window)
                WindowType.TaskManager -> LiveTaskManagerPreview()
                WindowType.Desktop, WindowType.Vm -> LiveLinuxPreview(window, projectState)
                else -> LiveGenericPreview(window, job)
            }
        }
    }
}

@Composable
private fun LiveAgentPreview(chat: NativeAgentChat?, job: ShellJob?, projectState: ProjectState?) {
    if (chat != null) {
        val chatState by chat.state.collectAsState()
        val tail = remember(chatState.items) { chatState.items.takeLast(4) }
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
                            "You: ${item.text}",
                            style = OrionType.secondary.copy(fontSize = 10.sp),
                            color = OrionColors.accentText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        is AgentText -> if (!item.thought) Text(
                            item.text,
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
            job?.summary?.ifBlank { "Agent session ready" } ?: "Agent session ready",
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
    var lines by remember(session) { mutableStateOf(session.liveScreenLines(8)) }
    LaunchedEffect(session) {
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
        Text("$ ", style = OrionType.code.copy(fontSize = 10.sp), color = Color(0xFF30D158))
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEach { line ->
                Text(
                    line,
                    style = OrionType.code.copy(fontSize = 9.5.sp, lineHeight = 12.sp),
                    color = Color(0xFFE5E5EA),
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
    val fileName = doc?.relativePath ?: window.ui["document"] ?: "No file open"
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

@Composable
private fun LiveGitPreview(projectState: ProjectState?) {
    val statusLines = remember(projectState?.gitStatus) {
        projectState?.gitStatus.orEmpty().lineSequence().filter { it.isNotBlank() }.take(7).toList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            if (statusLines.isEmpty()) "Working tree clean" else "${statusLines.size}+ changed files",
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = if (statusLines.isEmpty()) OrionColors.finished else OrionColors.needsYouText,
        )
        statusLines.forEach { line ->
            Text(line, style = OrionType.code.copy(fontSize = 9.5.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LiveFilesPreview(projectState: ProjectState?) {
    val entries = projectState?.entries.orEmpty().take(6)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            "/" + projectState?.directory.orEmpty(),
            style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
            color = OrionColors.accentText,
            maxLines = 1,
        )
        if (entries.isEmpty()) {
            Text("Folder empty", style = OrionType.secondary.copy(fontSize = 10.sp), color = OrionColors.secondaryLabel)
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
        Text("Performance Monitor", style = OrionType.secondary.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFF38BDF8))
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
