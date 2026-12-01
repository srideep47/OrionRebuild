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
    var alsoClose by rememberSaveable { mutableStateOf(false) }
    var recovery by rememberSaveable { mutableStateOf(shell.recoveryPending) }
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
    LaunchedEffect(shell.navigationVersion, shell.overviewRequested) {
        if (shell.overviewRequested) {
            overview = true; find = false; sheet = ""; menuId = null; stop = null; discardId = null; recovery = false
            revision = shell.navigationVersion
            manager.consumeOverviewRequest()
        } else if (revision != shell.navigationVersion) {
            revision = shell.navigationVersion
            overview = false; sheet = ""; menuId = null; stop = null; discardId = null; recovery = false
        }
    }
    BackHandler(enabled = overview || recovery || active != null) {
        when {
            menuId != null -> menuId = null
            sheet.isNotEmpty() -> sheet = ""
            overview -> overview = false
            else -> goHome()
        }
    }
    Box(Modifier.fillMaxSize().background(OrionColors.bg)) {
        Box(Modifier.fillMaxSize().then(if (menuId != null) Modifier.blur(14.dp) else Modifier)) {
            when {
                recovery -> ShellRecovery(shell, state.projects, ::goHome, onRecover, { w -> manager.dismissRecovery(); open(w) })
                overview -> ShellOverview(shell, state.projects, find, ::open, { menuId = it.id }, { launcher(null) },
                    { overview = false }, readJobLog)
                active == null -> ShellHome(state, shell, preview?.takeIf { it.first == shell.openWindows.firstOrNull()?.id }?.second,
                    launch, ::launcher, onNewProject, ::showOverview, ::activity, { recovery = true }, ::open, ::showJob,
                    { store.jobs.respond(it.id, "allow") })
                else -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)
                        .clip(OrionShapes.pane).background(OrionColors.bg).onGloballyPositioned { placement ->
                            val r = placement.boundsInWindow()
                            area = Rect(r.left.roundToInt(), r.top.roundToInt(), r.right.roundToInt(), r.bottom.roundToInt())
                        }) {
                        holder.SaveableStateProvider(active.id) { windowContent(active) }
                    }
                    if (!rememberKeyboardVisible()) {
                        WindowShelf(shell, active, state.projects, { showOverview(false) }, { launcher(active.projectId) },
                            { activity(0) }, ::goHome, manager::cycle, manager::returnToPoint)
                    }
                }
            }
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
        { job, response -> store.jobs.respond(job.id, response) }, { sheet = ""; manager.returnToPoint() }, onRecover)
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
