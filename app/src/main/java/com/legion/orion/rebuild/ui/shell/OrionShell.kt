package com.legion.orion.rebuild.ui.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlin.math.roundToInt

@Composable
fun OrionShell(
    state: WorkspaceUiState, store: ShellStore, onLaunch: (WindowType, String?, String?, Boolean) -> Unit,
    onNewProject: () -> Unit, onRecover: (ShellJob) -> Unit, readJobLog: (ShellJob) -> String = { "" },
    windowContent: @Composable (ShellWindow) -> Unit,
) {
    val shell by store.state.collectAsStateWithLifecycle()
    val manager = store.windows
    val active = shell.activeWindow
    var overview by rememberSaveable { mutableStateOf(false) }
    var find by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf("") }
    var launcherProject by rememberSaveable { mutableStateOf<String?>(null) }
    var activityTab by rememberSaveable { mutableIntStateOf(0) }
    var menuId by rememberSaveable { mutableStateOf<String?>(null) }
    var stop by rememberSaveable { mutableStateOf<String?>(null) }
    var discardId by rememberSaveable { mutableStateOf<String?>(null) }
    var bulkClose by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var alsoClose by rememberSaveable { mutableStateOf(false) }
    // v3: interrupted work is a banner on Home, never a wall in front of it.
    var recovery by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var projectMenu by rememberSaveable { mutableStateOf(false) }
    var storeOpen by rememberSaveable { mutableStateOf(false) }
    var revision by rememberSaveable { mutableLongStateOf(shell.navigationVersion) }
    val holder = rememberSaveableStateHolder()
    var heldIds by remember { mutableStateOf(emptySet<String>()) }
    val ids = shell.windows.map { it.id }.toSet()
    LaunchedEffect(ids) {
        (heldIds - ids).forEach(holder::removeState)
        heldIds = ids
    }
    val context = LocalContext.current
    var area by remember { mutableStateOf<Rect?>(null) }
    var preview by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    fun keepPreview() {
        val id = active?.id ?: return
        capturePanel(context, area) { bitmap -> preview = id to bitmap }
    }
    fun goHome() { keepPreview(); overview = false; recovery = false; manager.dismissRecovery(); manager.home() }
    fun showOverview(search: Boolean) { keepPreview(); find = search; overview = true }
    fun launcher(pid: String?) { launcherProject = pid ?: active?.projectId ?: state.selected?.id; sheet = "launcher" }
    fun activity(tab: Int) { activityTab = tab; sheet = "activity" }
    fun open(w: ShellWindow) { overview = false; recovery = false; sheet = ""; manager.focus(w.id) }
    fun showJob(job: ShellJob) { overview = false; recovery = false; sheet = ""; manager.openJob(job.id, jump = true) }
    fun closeWindow(w: ShellWindow) {
        if (state.sessions[w.id]?.document?.isDirty == true) discardId = w.id else manager.close(w.id)
    }
    val launch: LaunchTool = { type, pid, provider, background ->
        sheet = ""
        if (!background) overview = false
        onLaunch(type, pid, provider, background)
    }
    val project = active?.projectId ?: state.selected?.id
    val returnWindow = shell.returnPoint?.let { point -> shell.windows.firstOrNull { it.id == point.windowId && it.id != active?.id } }
    fun assistant() { sheet = "assistant" }
    val pair = shell.splitPanes()

    /** The window that backs a project tab, if one exists: open, or closed with work still running. */
    fun tabWindow(pid: String, tab: ProjectTab): ShellWindow? = store.state.value.windows.filter { w ->
        w.projectId == pid && w.type in tab.types &&
            (w.open || store.state.value.jobs.any { it.windowId == w.id && it.active })
    }.sortedBy { if (it.type == tab.opens) 0 else 1 }.firstOrNull()
    fun lastAgent(): String? = shell.windows.firstOrNull { it.type == WindowType.Agent && it.ui["view"] == "chat" }
        ?.ui?.get("provider")?.takeIf { name -> Agent.entries.any { it.name == name } }
    fun openTab(pid: String, tab: ProjectTab) {
        val existing = tabWindow(pid, tab)
        when {
            existing != null -> open(existing)
            tab == ProjectTab.Chat -> lastAgent()?.let { launch(WindowType.Agent, pid, it, false) } ?: run { picker = pid }
            else -> launch(tab.opens, pid, null, false)
        }
    }
    fun openProject(project: Project) {
        val last = shell.windows.firstOrNull { it.open && it.projectId == project.id && it.type.projectTab() != null }
        if (last != null) open(last) else openTab(project.id, ProjectTab.Chat)
    }
    /** Hold a tab: show it beside the current screen. */
    fun openBeside(tab: ProjectTab) {
        val current = active ?: return
        val pid = current.projectId ?: return
        if (current.type in tab.types) return
        var other = tabWindow(pid, tab)
        if (other == null) {
            val provider = if (tab == ProjectTab.Chat) lastAgent() ?: run { picker = pid; return } else null
            launch(tab.opens, pid, provider, true)
            other = tabWindow(pid, tab) ?: return
        }
        manager.setSplit(listOf(current.id, other.id))
        manager.focus(current.id)
    }
    val keyboardUp = rememberKeyboardVisible()
    // v3: opening Orion lands on Home; the last screen is one tap away on its project card.
    var startedHome by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!startedHome) { startedHome = true; if (store.state.value.activeId != null) manager.home() }
    }
    val pickAgent: (String?) -> Unit = { pid -> picker = pid }
    val keyboard = remember { FocusRequester() }
    var metaChord by remember { mutableStateOf(false) }
    LaunchedEffect(active?.id, overview, find) { if ((!overview && active == null) || (overview && !find)) keyboard.requestFocus() }
    LaunchedEffect(shell.navigationVersion, shell.overviewRequested) {
        if (shell.overviewRequested) {
            overview = true; find = false; sheet = ""; menuId = null; stop = null; discardId = null; recovery = false
            bulkClose = emptyList()
            revision = shell.navigationVersion
            manager.consumeOverviewRequest()
        } else if (revision != shell.navigationVersion) {
            revision = shell.navigationVersion
            bulkClose = emptyList()
            overview = false; sheet = ""; menuId = null; stop = null; discardId = null; recovery = false
        }
    }
    BackHandler(enabled = overview || recovery || active != null || sheet.isNotEmpty() || menuId != null || bulkClose.isNotEmpty()) {
        when {
            bulkClose.isNotEmpty() -> bulkClose = emptyList()
            menuId != null -> menuId = null
            sheet.isNotEmpty() -> sheet = ""
            overview -> overview = false
            else -> goHome()
        }
    }
    val navEnabled = !recovery && sheet.isEmpty() && menuId == null && stop == null && discardId == null && bulkClose.isEmpty()
    Box(Modifier.fillMaxSize().background(OrionColors.bg).onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (!navEnabled) return@onPreviewKeyEvent false
        val down = key.action == android.view.KeyEvent.ACTION_DOWN
        when (key.keyCode) {
            android.view.KeyEvent.KEYCODE_META_LEFT, android.view.KeyEvent.KEYCODE_META_RIGHT -> {
                if (down && key.repeatCount == 0) metaChord = false
                if (!down && !metaChord) goHome()
                true
            }
            else -> {
                if (!down) return@onPreviewKeyEvent false
                if (key.isMetaPressed) metaChord = true
                when {
                    key.isAltPressed && key.keyCode == android.view.KeyEvent.KEYCODE_TAB -> {
                        if (key.repeatCount == 0) manager.cycle(if (key.isShiftPressed) -1 else 1)
                        true
                    }
                    key.isMetaPressed && key.keyCode == android.view.KeyEvent.KEYCODE_SPACE -> { showOverview(true); true }
                    key.isMetaPressed && key.keyCode == android.view.KeyEvent.KEYCODE_O -> { if (key.repeatCount == 0) assistant(); true }
                    else -> false
                }
            }
        }
    }.focusRequester(keyboard).focusable()
        .osPullDown(edgeOnly = true, enabled = navEnabled) { left -> if (left) activity(0) else sheet = "controls" }) {
        if (!recovery && overview && !find) {
            HomeWallpaper(Modifier.matchParentSize(), switcher = true)
        }
        val framed = !recovery && !overview && active != null
        val projectId = active?.projectId?.takeIf { active.type.projectTab() != null }
        val tabs = (if (pair.isNotEmpty()) pair else listOfNotNull(active)).mapNotNull { it.type.projectTab() }.toSet()
        Column(Modifier.fillMaxSize().then(if (menuId != null) Modifier.blur(14.dp) else Modifier)) {
            if (framed) ProjectHeader(
                if (projectId != null) state.projects.nameOf(projectId) else active!!.displayTitle,
                if (projectId != null) shell.statusOf(projectId) else null, ::goHome,
                if (projectId != null) ({ projectMenu = true }) else null)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    recovery -> ShellRecovery(shell, state.projects, ::goHome, onRecover, { w -> manager.dismissRecovery(); open(w) })
                    overview && find -> ShellOverview(shell, state.projects, true, ::open, { menuId = it.id }, { launcher(null) },
                        { overview = false }, readJobLog)
                    overview -> OsSwitcher(shell, state.projects, preview, ::open, { menuId = it.id }, ::closeWindow,
                        { windows -> bulkClose = windows.map { it.id } }, { showOverview(true) }, { launcher(null) },
                        { first, second ->
                            manager.setSplit(listOf(first.id, second.id))
                            open(first)
                        })
                    active == null -> V3Home(state.projects, shell, ::openProject, onNewProject, { activity(0) }, ::assistant, ::showJob,
                        { recovery = true },
                        { shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen }.forEach { store.jobs.markSeen(it.id) } },
                        files = { launch(WindowType.Files, state.selected?.id ?: state.projects.firstOrNull()?.id, null, false) },
                        store = { storeOpen = true },
                        linux = { launch(WindowType.Desktop, state.selected?.id, null, false) },
                        settings = { launch(WindowType.Settings, null, null, false) })
                    active != null && pair.isNotEmpty() -> OsSplit(pair, active.id, shell.split!!.fraction, state.projects, shell::jobFor,
                        { id -> if (id != shell.activeId) manager.focus(id) },
                        { value -> manager.setSplit(pair.map { it.id }, value) },
                        { window -> manager.setSplit(emptyList()); manager.focus(window.id) },
                        { window -> menuId = window.id },
                        { bounds -> area = bounds }) { window ->
                        ProjectContent(window, pickAgent) { holder.SaveableStateProvider(window.id) { windowContent(window) } }
                    }
                    else -> Column(Modifier.fillMaxSize()) {
                        if (returnWindow != null) PillButton("‹ ${returnWindow.displayTitle}", manager::returnToPoint,
                            Modifier.padding(start = 8.dp, top = 4.dp).semantics { contentDescription = "Return to ${returnWindow.displayTitle}" })
                        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp)
                            .clip(OrionShapes.pane).background(OrionColors.bg).onGloballyPositioned { placement ->
                                val r = placement.boundsInWindow()
                                area = Rect(r.left.roundToInt(), r.top.roundToInt(), r.right.roundToInt(), r.bottom.roundToInt())
                            }) {
                            ProjectContent(active, pickAgent) { holder.SaveableStateProvider(active.id) { windowContent(active) } }
                        }
                    }
                }
            }
            if (framed && projectId != null && !keyboardUp) ProjectTabBar(tabs, false, { tab -> openTab(projectId, tab) }, ::openBeside)
        }
        val target = shell.windows.firstOrNull { it.id == menuId }
        if (target != null) {
            val jobs = shell.jobs.filter { it.windowId == target.id && it.active }
            WindowMenu(target, shell.jobFor(target), jobs, state.projects, { menuId = null }, { open(target) },
                { manager.pin(target.id) }, { closeWindow(target) }, { id, close -> stop = id; alsoClose = close },
                { launch(WindowType.Git, target.projectId, null, false) })
        }
    }
    if (sheet == "launcher") ShellLauncher(shell, state.projects, launcherProject, { sheet = "" }, launch,
        { sheet = ""; onNewProject() }, ::open)
    if (sheet == "activity") ActivitySheet(shell, state.projects, activityTab, { sheet = "" }, ::showJob,
        { job, response -> job.requestId?.let { store.jobs.respond(job.id, response, it) } }, { sheet = ""; manager.returnToPoint() }, onRecover)
    if (sheet == "assistant") OrionSheet("Assistant", { sheet = "" }) {
        val live = shell.jobs.firstOrNull { job ->
            job.active && job.projectId == project && job.kind == JobKind.Agent &&
                shell.windows.any { it.id == job.windowId && it.ui["view"] == "chat" }
        }
        if (live != null) OrionRow("Continue ${live.title}", onClick = { showJob(live) })
        listOf(Agent.Antigravity, Agent.Gemini, Agent.Codex, Agent.Claude, Agent.Grok).forEach { agent ->
            OrionRow(agent.label, onClick = { launch(WindowType.Agent, project, agent.name, false) })
        }
    }
    if (sheet == "controls") OrionSheet("Controls", { sheet = "" }) {
        val running = shell.jobs.count { it.active }
        ShellText("$running ${if (running == 1) "active job" else "active jobs"}", size = 15, color = OrionColors.label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Jobs", { activity(0) })
            PillButton("Settings", { launch(WindowType.Settings, project, null, false) })
            PillButton("Open app", { launcher(project) })
        }
    }
    picker?.let { pid ->
        val name = state.projects.nameOf(pid)
        val current = active?.takeIf { it.projectId == pid && it.type == WindowType.Agent }?.ui?.get("provider")
            ?.let { n -> Agent.entries.firstOrNull { it.name == n } }
        val running = shell.windows.filter { it.open && it.projectId == pid && it.type == WindowType.Agent }
            .mapNotNull { w -> Agent.entries.firstOrNull { it.name == w.ui["provider"] } }.toSet()
        AgentPickerSheet(name, current, running, { picker = null }, { agent ->
            picker = null
            val existing = shell.windows.firstOrNull { it.open && it.projectId == pid && it.type == WindowType.Agent && it.ui["provider"] == agent.name }
            if (existing != null) open(existing) else launch(WindowType.Agent, pid, agent.name, false)
        }, { picker = null; launch(WindowType.Agent, pid, null, false) })
    }
    if (projectMenu) active?.projectId?.let { pid ->
        val current = active
        ProjectMenuSheet(state.projects.nameOf(pid), { projectMenu = false }, { projectMenu = false; picker = pid },
            allWindows = { projectMenu = false; showOverview(false) },
            split = if (pair.isNotEmpty()) ({ projectMenu = false; manager.setSplit(emptyList()) }) else null,
            closeTab = { projectMenu = false; closeWindow(current) },
            tools = { projectMenu = false; launcher(pid) },
            settings = { projectMenu = false; launch(WindowType.Settings, null, null, false) })
    }
    if (storeOpen) OrionSheet("App Store", { storeOpen = false }) {
        ListCard(color = OrionColors.surface2) {
            OrionRow("Coding agents", value = "Claude, Codex, Antigravity…", onClick = { storeOpen = false; launch(WindowType.Agent, state.selected?.id, null, false) })
            OrionRow("Linux packages", value = "Ubuntu", onClick = { storeOpen = false; launch(WindowType.Packages, state.selected?.id, null, false) })
        }
    }
    if (bulkClose.isNotEmpty()) {
        val windows = shell.openWindows.filter { it.id in bulkClose }
        val dirty = windows.mapNotNull { w -> state.sessions[w.id]?.document?.takeIf { it.isDirty }?.relativePath }
        val warning = if (dirty.isEmpty()) "Their jobs keep running." else "Unsaved edits in ${dirty.joinToString()} will be discarded. Their jobs keep running."
        Confirmation("Close ${windows.size} windows?", warning, if (dirty.isEmpty()) "Close windows" else "Discard and close",
            dismiss = { bulkClose = emptyList() }) {
            windows.forEach { manager.close(it.id) }
            bulkClose = emptyList()
        }
    }
    shell.jobs.firstOrNull { it.id == stop }?.let { job ->
        val close = alsoClose
        val dirty = state.sessions[job.windowId]?.document?.takeIf { close && it.isDirty }
        val message = "This ends the running process for ${job.title}." +
            if (dirty != null) " Unsaved edits to ${dirty.relativePath} will be discarded." else ""
        val action = if (dirty != null) "Stop, discard and close" else if (close) "Stop and close" else "Stop job"
        Confirmation(if (close) "Stop and close?" else "Stop ${job.title}?", message, action, { stop = null },
            cancel = if (dirty != null) "Keep editing" else "Cancel", onCancel = {
                stop = null
                if (dirty != null) manager.focus(job.windowId)
            }) {
            if (store.jobs.stop(job.id) && close) manager.close(job.windowId)
            stop = null
        }
    }
    discardId?.let { id ->
        val doc = state.sessions[id]?.document
        Confirmation("Discard unsaved changes?", "${doc?.relativePath ?: "This file"} has unsaved edits.",
            "Discard and close", { discardId = null }, cancel = "Keep editing",
            onCancel = { discardId = null; manager.focus(id) }) {
            discardId = null
            manager.close(id)
        }
    }
}

@Composable
private fun WindowMenu(w: ShellWindow, job: ShellJob?, live: List<ShellJob>, projects: List<Project>, dismiss: () -> Unit,
                       open: () -> Unit, pin: () -> Unit, close: () -> Unit, stop: (String, Boolean) -> Unit, diff: () -> Unit) {
    val height = LocalConfiguration.current.screenHeightDp
    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha = .55f)).clickable(onClick = dismiss)
            .semantics { contentDescription = "Dismiss window actions" })
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (height > 620) 56.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().background(OrionColors.surface1, RoundedCornerShape(20.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProjectMark(projects, w.projectId, TileSize.Overview)
                    ShellText(w.displayTitle, Modifier.weight(1f), size = 16, bold = true, color = OrionColors.label)
                    if (job != null) { StatusGlyph(job.state, size = 16.dp); ShellText(job.state.label) }
                }
                if (job != null && job.summary.isNotBlank()) ShellText(job.summary, lines = 3, color = OrionColors.label, size = 14)
                ShellText(projects.nameOf(w.projectId) + " · " + w.type.label, size = 12)
            }
            Box {
                val actions = buildList {
                    add(OrionMenuAction("Open", open, OrionIcons.OpenWindow))
                    // Diffs belong to code work. Files, Settings and similar windows have no changes of their own to review.
                    if (w.projectId != null && w.type in listOf(WindowType.Editor, WindowType.Agent, WindowType.Git, WindowType.Terminal))
                        add(OrionMenuAction("Review diff", diff, OrionIcons.ReviewDiff))
                    add(OrionMenuAction(if (w.pinned) "Unpin from shelf" else "Pin to shelf", pin, OrionIcons.Pin, dividerAfter = w.open))
                    if (w.open) add(OrionMenuAction("Close window", close, OrionIcons.CloseWindow,
                        subtitle = if (live.isNotEmpty()) "Work keeps running" else null))
                    live.forEach { j ->
                        add(OrionMenuAction(if (live.size == 1) "Stop job…" else "Stop ${j.title}…", { stop(j.id, false) },
                            OrionIcons.StopJob, subtitle = "Ends the process", destructive = true))
                    }
                    if (w.open && live.size == 1) add(OrionMenuAction("Stop and close…", { stop(live.single().id, true) }, destructive = true))
                }
                OrionContextMenu(actions, onDismiss = dismiss)
            }
        }
    }
}

@Composable
private fun ProjectContent(window: ShellWindow, pick: (String?) -> Unit, content: @Composable () -> Unit) {
    val inProject = window.projectId != null && window.type.projectTab() != null
    val actions = remember(window.id, window.projectId) { ProjectActions { pick(window.projectId) } }
    CompositionLocalProvider(LocalProjectFrame provides inProject, LocalProjectActions provides actions) { content() }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

// Keep only the last pane preview in memory. A relaunch can still render the tool's icon.
private fun capturePanel(context: Context, bounds: Rect?, onReady: (ImageBitmap) -> Unit) {
    val window = context.activity()?.window ?: return
    val rect = bounds ?: return
    if (rect.isEmpty || !window.decorView.isAttachedToWindow) return
    val width = 320.coerceAtMost(rect.width())
    val height = (width.toLong() * rect.height() / rect.width()).toInt().coerceIn(1, 800)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        PixelCopy.request(window, rect, bitmap, { code -> if (code == PixelCopy.SUCCESS) onReady(bitmap.asImageBitmap()) },
            Handler(Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        // The window can detach between the layout callback and the copy request.
    }
}

/**
 * Whether the on-screen keyboard is up. The activity uses adjustResize without edge-to-edge, so Compose's
 * IME inset stays 0. The visible window frame still shrinks when the keyboard opens.
 */
@Composable
internal fun rememberKeyboardVisible(): Boolean {
    val view = LocalView.current
    var visible by remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val frame = Rect()
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            view.getWindowVisibleDisplayFrame(frame)
            val screen = view.rootView.height
            visible = screen > 0 && screen - frame.bottom > screen * 0.15f
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return visible
}
