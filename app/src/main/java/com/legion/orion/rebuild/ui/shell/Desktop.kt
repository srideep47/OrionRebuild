package com.legion.orion.rebuild.ui.shell

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Orion's desktop: apps on the desktop, apps open in windows, and a taskbar that lives as a thin card on any
 * screen edge. Orion adds no edge-swipe navigation of its own, so Android's system gestures keep working.
 */

internal data class OsApp(
    val id: String, val label: String, val top: Color, val bottom: Color,
    val icon: ImageVector? = null, val drawable: Int? = null, val monogram: String? = null, val ink: Color = Color.White,
)

private val Blue = Color(0xFF36A3FF)
private val DeepBlue = Color(0xFF0A6CFF)

internal val osApps = listOf(
    OsApp("files", "Files", Blue, DeepBlue, drawable = R.drawable.os_home_files),
    OsApp("terminal", "Terminal", Color(0xFF3A3A3C), Color(0xFF161618), icon = OrionIcons.Terminal, ink = Color(0xFF30D158)),
    OsApp("Claude", "Claude Code", Color(0xFFF0A27F), Color(0xFFD97757), monogram = "CC", ink = Color(0xFF2B1209)),
    OsApp("Codex", "Codex", Color.White, Color(0xFFDADADF), monogram = "CX", ink = Color.Black),
    OsApp("Antigravity", "Antigravity", Color(0xFFA8C7FA), Color(0xFF4285F4), monogram = "AG"),
    OsApp("Gemini", "Gemini", Color(0xFFD7AEFB), Color(0xFF8E5CF7), monogram = "G"),
    OsApp("Grok", "Grok", Color(0xFF4A4A4E), Color(0xFF0B0B0C), monogram = "GB"),
    OsApp("browser", "Browser", Color.White, Color(0xFFE9E9EE), drawable = R.drawable.os_home_browser, ink = Color(0xFF0A84FF)),
    OsApp("linux", "Linux Apps", Color(0xFFFF9A62), Color(0xFFE95420), icon = OrionIcons.LinuxDesktop),
    OsApp("store", "App Store", Blue, DeepBlue, drawable = R.drawable.os_home_store),
    OsApp("activity", "Activity", Color(0xFF5BE27E), Color(0xFF28B446), drawable = R.drawable.os_home_activity),
    OsApp("settings", "Settings", Color(0xFF9A9AA0), Color(0xFF5A5A5F), drawable = R.drawable.os_home_settings),
)
private val pinned = listOf("files", "terminal", "Claude", "Codex", "Antigravity", "browser")

internal fun ShellWindow.appId(): String = when (type) {
    WindowType.Agent -> ui["provider"]?.takeIf { p -> Agent.entries.any { it.name == p } } ?: "agents"
    WindowType.Files, WindowType.Editor, WindowType.Projects -> "files"
    WindowType.Terminal -> "terminal"
    WindowType.Browser, WindowType.Preview -> "browser"
    WindowType.Settings -> "settings"
    WindowType.Desktop, WindowType.Vm -> "linux"
    WindowType.Packages -> "store"
    WindowType.Git -> "git"
    WindowType.Build -> "build"
}

internal fun appFor(window: ShellWindow): OsApp = osApps.firstOrNull { it.id == window.appId() }
    ?: OsApp(window.appId(), window.type.label, Color(0xFF636366), Color(0xFF3A3A3C), icon = window.type.icon())

/** Launches from the desktop and Spotlight; Files and agents can hand a window an app to open in a folder. */
internal val LocalLaunch = staticCompositionLocalOf<LaunchTool?> { null }

@Composable
fun OrionDesktop(
    state: WorkspaceUiState, store: ShellStore, launch: (WindowType, String?, String?, Boolean) -> Unit,
    onRecover: (ShellJob) -> Unit, folders: () -> List<String>, openFolder: (String) -> String?,
    windowContent: @Composable (ShellWindow) -> Unit,
) {
    val shell by store.state.collectAsStateWithLifecycle()
    val manager = store.windows
    var overlay by rememberSaveable { mutableStateOf("") }
    var pickerFor by rememberSaveable { mutableStateOf<String?>(null) }
    var barOpen by rememberSaveable { mutableStateOf(false) }
    val holder = rememberSaveableStateHolder()
    var heldIds by remember { mutableStateOf(emptySet<String>()) }
    val ids = shell.windows.map { it.id }.toSet()
    LaunchedEffect(ids) { (heldIds - ids).forEach(holder::removeState); heldIds = ids }
    val keyboardUp = rememberKeyboardVisible()
    // Opening Orion shows a clean desktop; windows from last time wait in the taskbar.
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!started) { started = true; manager.minimizeAll() } }
    val visible = shell.windows.filter { it.open && it.ui["min"] != "1" }
    val active = shell.activeWindow?.takeIf { it.ui["min"] != "1" }
    val attention = shell.attention.size

    BackHandler(enabled = overlay.isNotEmpty() || pickerFor != null || barOpen || active != null) {
        when {
            pickerFor != null -> pickerFor = null
            overlay.isNotEmpty() -> overlay = ""
            barOpen -> barOpen = false
            active != null -> manager.minimize(active.id)
        }
    }

    fun openApp(id: String) {
        overlay = ""; barOpen = false
        when (id) {
            "files" -> launch(WindowType.Files, DRIVE_ID, null, false)
            "terminal" -> launch(WindowType.Terminal, DRIVE_ID, null, false)
            "browser" -> launch(WindowType.Browser, null, null, false)
            "settings" -> launch(WindowType.Settings, null, null, false)
            "linux" -> launch(WindowType.Desktop, null, null, false)
            "store" -> overlay = "store"
            "activity" -> overlay = "activity"
            else -> Agent.entries.firstOrNull { it.name == id }?.let { launch(WindowType.Agent, null, it.name, false) }
        }
    }
    fun focus(w: ShellWindow) { barOpen = false; overlay = ""; manager.focus(w.id) }
    /** Windows tiled together stay a combination in the taskbar until one is closed or taken out of the split. */
    fun groupOf(w: ShellWindow): List<ShellWindow> {
        val id = w.ui["group"]?.takeIf { it.isNotEmpty() } ?: return listOf(w)
        return shell.windows.filter { it.open && it.ui["group"] == id }.takeIf { it.size >= 2 } ?: listOf(w)
    }
    fun ungroup(w: ShellWindow) {
        groupOf(w).filter { it.id != w.id }.forEach { manager.saveUi(it.id, mapOf("group" to "", "mode" to "max")) }
        manager.saveUi(w.id, mapOf("group" to ""))
    }
    fun closeWindow(w: ShellWindow) { if (groupOf(w).size > 1) ungroup(w); manager.close(w.id) }
    fun minimize(w: ShellWindow) { groupOf(w).forEach { manager.minimize(it.id) } }
    fun showGroup(members: List<ShellWindow>) { barOpen = false; overlay = ""; members.asReversed().forEach { manager.focus(it.id) } }

    val launcher: LaunchTool = { type, pid, provider, background -> overlay = ""; barOpen = false; launch(type, pid, provider, background) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val compact = maxWidth < 600.dp
        val areaW = maxWidth
        val areaH = maxHeight
        HomeWallpaper(Modifier.matchParentSize())
        DesktopIcons(compact, shell, ::openApp, onRecover, { lost -> lost.forEach { store.jobs.markSeen(it.id) } })

        visible.asReversed().forEach { w ->
            key(w.id) {
                WindowFrame(w, w.id == active?.id, compact, areaW, areaH, windowTitle(w, state),
                    onFocus = { if (shell.activeId != w.id) manager.focus(w.id) },
                    onClose = { closeWindow(w) }, onMinimize = { minimize(w) },
                    onMode = { mode ->
                        // Tiling one half puts the next window in the other half, and the two become a combination.
                        val other = if (mode == "left") "right" else if (mode == "right") "left" else null
                        val partner = if (other != null) groupOf(w).firstOrNull { it.id != w.id }
                            ?: visible.firstOrNull { it.id != w.id }
                            ?: shell.windows.firstOrNull { it.open && it.id != w.id } else null
                        if (other != null && partner != null) {
                            val group = "g" + w.id.take(8)
                            (groupOf(w) + groupOf(partner)).distinctBy { it.id }.filter { it.id != w.id && it.id != partner.id }
                                .forEach { manager.saveUi(it.id, mapOf("group" to "")) }
                            manager.saveUi(partner.id, mapOf("mode" to other, "group" to group))
                            manager.saveUi(w.id, mapOf("mode" to mode, "group" to group))
                            manager.focus(partner.id)
                        } else {
                            if (groupOf(w).size > 1) ungroup(w)
                            manager.saveUi(w.id, mapOf("mode" to mode))
                        }
                        manager.focus(w.id)
                    },
                    onBounds = { x, y, width, height -> manager.saveUi(w.id, mapOf("x" to "$x", "y" to "$y", "w" to "$width", "h" to "$height")) },
                    onNewWindow = { openApp(w.appId()) }) {
                    holder.SaveableStateProvider(w.id) {
                        val actions = remember(w.id, w.projectId) { ProjectActions { pickerFor = w.projectId } }
                        CompositionLocalProvider(LocalProjectFrame provides true, LocalProjectActions provides actions,
                            LocalLaunch provides launcher) { windowContent(w) }
                    }
                }
            }
        }

        if (!keyboardUp) EdgeBar(shell, active, barOpen, { barOpen = it }, compact, attention,
            onSearch = { barOpen = false; overlay = "search" },
            onDesktop = { barOpen = false; manager.minimizeAll() },
            onWindow = { members ->
                val shown = members.all { it.ui["min"] != "1" } && members.any { it.id == active?.id }
                if (shown) { barOpen = false; members.forEach { manager.minimize(it.id) } } else showGroup(members)
            },
            groups = ::groupOf, onApp = ::openApp, onClose = { members -> members.forEach(::closeWindow) },
            onControl = { barOpen = false; overlay = "control" }, onActivity = { barOpen = false; overlay = "activity" })
    }

    when (overlay) {
        "search" -> Spotlight({ overlay = "" }, ::openApp, folders) { rel ->
            overlay = ""
            openFolder(rel)?.let { launch(WindowType.Files, it, null, false) }
        }
        "control" -> ControlCenter(shell, store, { overlay = "" }, { overlay = "activity" }, { openApp("settings") })
        "activity" -> ActivitySheet(shell, state.projects, 0, { overlay = "" }, { job -> overlay = ""; manager.openJob(job.id) },
            { job, response -> job.requestId?.let { store.jobs.respond(job.id, response, it) } }, { overlay = "" }, onRecover)
        "store" -> OrionSheet("App Store", { overlay = "" }) {
            ListCard(color = OrionColors.surface2) {
                OrionRow("Coding agents", value = "Install and sign in", onClick = { overlay = ""; launch(WindowType.Agent, DRIVE_ID, null, false) })
                OrionRow("Linux packages", value = "Ubuntu", onClick = { overlay = ""; launch(WindowType.Packages, DRIVE_ID, null, false) })
            }
        }
    }
    pickerFor?.let { pid ->
        val running = shell.windows.filter { it.open && it.projectId == pid && it.type == WindowType.Agent }
            .mapNotNull { w -> Agent.entries.firstOrNull { it.name == w.ui["provider"] } }.toSet()
        AgentPickerSheet(state.projects.nameOf(pid), null, running, { pickerFor = null }, { agent ->
            pickerFor = null
            launch(WindowType.Agent, pid, agent.name, false)
        }, { pickerFor = null; launch(WindowType.Agent, DRIVE_ID, null, false) })
    }
}

private fun windowTitle(w: ShellWindow, state: WorkspaceUiState): String {
    val folder = w.projectId?.takeIf { it != DRIVE_ID }?.let { state.projects.nameOf(it) }
    return when (w.type) {
        WindowType.Terminal -> listOfNotNull("Terminal", folder).joinToString(" — ")
        WindowType.Agent -> if (w.projectId == null) appFor(w).label else w.title.replace(" · ", " — ")
        WindowType.Files -> w.displayTitle.removePrefix("Files · ").let { if (it == "Files") "Files" else "Files — $it" }
        else -> w.displayTitle
    }
}

// ---------------------------------------------------------------------------------------------
// Desktop

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DesktopIcons(compact: Boolean, shell: ShellState, open: (String) -> Unit, restart: (ShellJob) -> Unit,
                         dismiss: (List<ShellJob>) -> Unit) {
    val lost = shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen }
    Column(Modifier.fillMaxSize().padding(top = 14.dp, start = 8.dp, end = 8.dp)) {
        if (lost.isNotEmpty()) Row(Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF2C2C2E).copy(alpha = .82f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (lost.size == 1) "1 session stopped when Orion closed" else "${lost.size} sessions stopped when Orion closed",
                Modifier.weight(1f), style = OrionType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = Color.White)
            PillButton("Restart", { lost.filter { it.restartable }.forEach(restart) }, style = PillStyle.Primary)
            PillButton("Dismiss", { dismiss(lost) })
        }
        LazyVerticalGrid(GridCells.Adaptive(if (compact) 80.dp else 100.dp), Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 20.dp)) {
            items(osApps, key = { it.id }) { app ->
                Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { open(app.id) }
                    .semantics(mergeDescendants = true) { contentDescription = app.label }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppGlyph(app, if (compact) 58.dp else 66.dp)
                    Text(app.label, style = OrionType.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = .6f), blurRadius = 4f)),
                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun AppGlyph(app: OsApp, size: Dp) {
    // Apple's icon grid: a continuous rounded square at about 22.5% corner radius.
    Box(Modifier.size(size).shadow(4.dp, RoundedCornerShape(size * .225f))
        .background(Brush.verticalGradient(listOf(app.top, app.bottom)), RoundedCornerShape(size * .225f)),
        contentAlignment = Alignment.Center) {
        when {
            app.drawable != null -> Icon(painterResource(app.drawable), null, Modifier.size(size * .52f), tint = app.ink)
            app.icon != null -> Icon(app.icon, null, Modifier.size(size * .5f), tint = app.ink)
            else -> Text(app.monogram.orEmpty(), style = OrionType.rowTitle.copy(fontSize = (size.value * .32f).sp, fontWeight = FontWeight.Bold),
                color = app.ink)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Windows

@Composable
private fun BoxScope.WindowFrame(
    w: ShellWindow, active: Boolean, compact: Boolean, areaW: Dp, areaH: Dp, title: String,
    onFocus: () -> Unit, onClose: () -> Unit, onMinimize: () -> Unit, onMode: (String) -> Unit,
    onBounds: (Int, Int, Int, Int) -> Unit, onNewWindow: () -> Unit, content: @Composable () -> Unit,
) {
    val mode = w.ui["mode"] ?: if (compact) "max" else "float"
    val density = LocalDensity.current.density
    val portrait = areaH > areaW
    val minW = 260f; val minH = 220f
    var fw by remember(w.id) { mutableFloatStateOf(w.ui["w"]?.toFloatOrNull() ?: minOf(areaW.value * .86f, 760f)) }
    var fh by remember(w.id) { mutableFloatStateOf(w.ui["h"]?.toFloatOrNull() ?: minOf(areaH.value * .72f, 620f)) }
    var fx by remember(w.id) { mutableFloatStateOf(w.ui["x"]?.toFloatOrNull() ?: (areaW.value - fw) / 2) }
    var fy by remember(w.id) { mutableFloatStateOf(w.ui["y"]?.toFloatOrNull() ?: (areaH.value - fh) / 3) }
    val cw = fw.coerceIn(minW.coerceAtMost(areaW.value), areaW.value)
    val ch = fh.coerceIn(minH.coerceAtMost(areaH.value), areaH.value)
    val cx = fx.coerceIn(0f, (areaW.value - cw).coerceAtLeast(0f))
    val cy = fy.coerceIn(0f, (areaH.value - 40f).coerceAtLeast(0f))
    val focus by rememberUpdatedState(onFocus)
    val placement = when (mode) {
        "max" -> Modifier.fillMaxSize()
        "left" -> if (portrait) Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.5f)
            else Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(.5f)
        "right" -> if (portrait) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.5f)
            else Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.5f)
        else -> Modifier.offset { IntOffset((cx * density).roundToInt(), (cy * density).roundToInt()) }.size(cw.dp, ch.dp)
    }
    val floating = mode == "float"
    val shape = if (mode == "max") RoundedCornerShape(0.dp) else RoundedCornerShape(12.dp)
    Column(placement.padding(if (mode == "max") 0.dp else 3.dp)
        .shadow(if (mode == "max") 0.dp else if (active) 22.dp else 8.dp, shape).clip(shape).background(OrionColors.bg)
        .then(if (mode == "max") Modifier else Modifier.border(.5.dp, Color.White.copy(alpha = if (active) .2f else .1f), shape))
        .pointerInput(w.id) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); focus() } }) {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().height(if (compact) 40.dp else 38.dp)
            .background(if (active) Color(0xFF2A2A2D) else Color(0xFF1E1E20))
            .pointerInput(w.id, mode) {
                detectTapGestures(onDoubleTap = { onMode(if (mode == "max") "float" else "max") })
            }
            .then(if (floating) Modifier.pointerInput(w.id) {
                detectDragGestures(onDragStart = { fx = cx; fy = cy }, onDragEnd = { onBounds(fx.roundToInt(), fy.roundToInt(), fw.roundToInt(), fh.roundToInt()) }) { change, drag ->
                    change.consume(); fx += drag.x / density; fy += drag.y / density
                }
            } else Modifier)
            .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TrafficLight(Color(0xFFFF5F57), active, "Close $title", onClose)
            TrafficLight(Color(0xFFFEBC2E), active, "Minimize $title", onMinimize)
            TrafficLight(Color(0xFF28C840), active, if (mode == "max") "Exit full screen" else "Full screen") {
                onMode(if (mode == "max") "float" else "max")
            }
            Text(title, Modifier.weight(1f).padding(horizontal = 6.dp), style = OrionType.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = if (active) OrionColors.label else OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center)
            Box {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { menu = true }
                    .semantics { contentDescription = "Window layout" }, contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.Split, null, Modifier.size(17.dp), tint = OrionColors.secondaryLabel)
                }
                if (menu) OrionContextMenu(listOf(
                    OrionMenuAction("Full screen", { menu = false; onMode("max") }, OrionIcons.OpenWindow),
                    OrionMenuAction("Floating window", { menu = false; onMode("float") }, OrionIcons.BrowserWindow),
                    OrionMenuAction(if (portrait) "Top half" else "Left half", { menu = false; onMode("left") }, OrionIcons.Split),
                    OrionMenuAction(if (portrait) "Bottom half" else "Right half", { menu = false; onMode("right") }, OrionIcons.Split, dividerAfter = true),
                    OrionMenuAction("New window", { menu = false; onNewWindow() }, OrionIcons.Add),
                    OrionMenuAction("Minimize", { menu = false; onMinimize() }),
                    OrionMenuAction("Close window", { menu = false; onClose() }, OrionIcons.CloseWindow, destructive = true),
                ), { menu = false }, compact = true)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            content()
            if (floating) Box(Modifier.align(Alignment.BottomEnd).size(28.dp)
                .pointerInput(w.id) {
                    detectDragGestures(onDragStart = { fw = cw; fh = ch }, onDragEnd = { onBounds(fx.roundToInt(), fy.roundToInt(), fw.roundToInt(), fh.roundToInt()) }) { change, drag ->
                        change.consume(); fw += drag.x / density; fh += drag.y / density
                    }
                }.semantics { contentDescription = "Resize window" }, contentAlignment = Alignment.BottomEnd) {
                Box(Modifier.padding(5.dp).size(10.dp).border(2.dp, Color.White.copy(alpha = .35f), RoundedCornerShape(bottomEnd = 6.dp)))
            }
        }
    }
}

@Composable
private fun TrafficLight(color: Color, active: Boolean, label: String, onClick: () -> Unit) {
    Box(Modifier.size(30.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(14.dp).background(if (active) color else Color(0xFF4A4A4E), CircleShape)
            .border(.5.dp, Color.Black.copy(alpha = .25f), CircleShape))
    }
}

// ---------------------------------------------------------------------------------------------
// Edge bar: a thin card on any screen edge. Tap it or swipe in from it to open; drag it to move it.

private enum class Edge { Left, Right, Top, Bottom }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxScope.EdgeBar(
    shell: ShellState, active: ShellWindow?, open: Boolean, setOpen: (Boolean) -> Unit, compact: Boolean, attention: Int,
    onSearch: () -> Unit, onDesktop: () -> Unit, onWindow: (List<ShellWindow>) -> Unit, groups: (ShellWindow) -> List<ShellWindow>,
    onApp: (String) -> Unit, onClose: (List<ShellWindow>) -> Unit, onControl: () -> Unit, onActivity: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("desktop", Context.MODE_PRIVATE) }
    var edge by remember { mutableStateOf(Edge.entries.getOrElse(prefs.getInt("edge", 1)) { Edge.Right }) }
    var along by remember { mutableFloatStateOf(prefs.getFloat("along", .5f)) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density
    val vertical = edge == Edge.Left || edge == Edge.Right
    val windows = shell.windows.filter { it.open }
    val running = windows.map { it.appId() }.toSet()
    BoxWithConstraints(Modifier.matchParentSize()) {
        val w = maxWidth.value; val h = maxHeight.value
        if (open) Spacer(Modifier.matchParentSize().background(Color.Black.copy(alpha = .25f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { setOpen(false) }
            .semantics { contentDescription = "Close taskbar" })
        val handleLong = 64f; val handleThick = 26f
        val hx = when (edge) { Edge.Left -> 0f; Edge.Right -> w - handleThick; else -> (w - handleLong) * along }
        val hy = when (edge) { Edge.Top -> 0f; Edge.Bottom -> h - handleThick; else -> (h - handleLong) * along }
        if (!open) {
            var started by remember { mutableLongStateOf(0L) }
            Box(Modifier.offset { IntOffset(((hx + dragX) * density).roundToInt(), ((hy + dragY) * density).roundToInt()) }
                .size(if (vertical) handleThick.dp else handleLong.dp, if (vertical) handleLong.dp else handleThick.dp)
                .pointerInput(edge) {
                    detectTapGestures { setOpen(true) }
                }
                .pointerInput(edge) {
                    detectDragGestures(
                        onDragStart = { started = System.currentTimeMillis(); dragX = 0f; dragY = 0f },
                        onDragEnd = {
                            val inward = when (edge) { Edge.Left -> dragX; Edge.Right -> -dragX; Edge.Top -> dragY; Edge.Bottom -> -dragY }
                            val sideways = if (vertical) abs(dragY) else abs(dragX)
                            if (inward > 24f && inward > sideways && System.currentTimeMillis() - started < 450) {
                                setOpen(true)
                            } else {
                                // Move: snap to the edge nearest the finger.
                                val cx = hx + dragX + (if (vertical) handleThick else handleLong) / 2
                                val cy = hy + dragY + (if (vertical) handleLong else handleThick) / 2
                                val next = listOf(Edge.Left to cx, Edge.Right to w - cx, Edge.Top to cy, Edge.Bottom to h - cy).minBy { it.second }.first
                                edge = next
                                along = if (next == Edge.Left || next == Edge.Right) ((cy - handleLong / 2) / (h - handleLong)).coerceIn(0f, 1f)
                                    else ((cx - handleLong / 2) / (w - handleLong)).coerceIn(0f, 1f)
                                prefs.edit().putInt("edge", next.ordinal).putFloat("along", along).apply()
                            }
                            dragX = 0f; dragY = 0f
                        },
                        onDragCancel = { dragX = 0f; dragY = 0f },
                    ) { change, drag -> change.consume(); dragX += drag.x / density; dragY += drag.y / density }
                }
                .semantics { contentDescription = "Taskbar. Tap to open, drag to move" + if (attention > 0) ". $attention need you" else "" },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (vertical) 6.dp else 52.dp, if (vertical) 52.dp else 6.dp).shadow(3.dp, CircleShape)
                    .background(Color.White.copy(alpha = .72f), CircleShape))
                if (attention > 0) Box(Modifier.align(if (vertical) Alignment.TopCenter else Alignment.CenterStart).size(8.dp)
                    .background(OrionColors.needsYou, CircleShape))
            }
        } else {
            val panel = Modifier.shadow(24.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF242427).copy(alpha = .94f)).border(.5.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(22.dp))
            val iconSize = if (compact) 44.dp else 50.dp
            val items: @Composable (Boolean) -> Unit = { column ->
                BarButton(OrionIcons.Search, "Search", onSearch)
                BarButton(OrionIcons.Overview, "Show desktop", onDesktop)
                BarDivider(column)
                windows.map(groups).distinctBy { members -> members.map { it.id }.sorted() }.forEach { members ->
                    key(members.joinToString { it.id }) {
                        var menu by remember { mutableStateOf(false) }
                        val focused = members.any { it.id == active?.id }
                        Box {
                            if (members.size == 1) BarApp(appFor(members[0]), windowShort(members[0]), iconSize, running = true, focused = focused,
                                onClick = { onWindow(members) }, onHold = { menu = true })
                            else BarGroup(members, iconSize, focused, onClick = { onWindow(members) }, onHold = { menu = true })
                            if (menu) OrionContextMenu(buildList {
                                add(OrionMenuAction(if (members.size == 1) windowShort(members[0]) else "Show split", { menu = false; onWindow(members) }, OrionIcons.OpenWindow))
                                if (members.size == 1) add(OrionMenuAction("New window", { menu = false; onApp(members[0].appId()) }, OrionIcons.Add))
                                add(OrionMenuAction(if (members.size == 1) "Close window" else "Close both", { menu = false; onClose(members) },
                                    OrionIcons.CloseWindow, destructive = true))
                            }, { menu = false }, compact = true)
                        }
                    }
                }
                if (windows.isNotEmpty()) BarDivider(column)
                pinned.filter { it !in running }.mapNotNull { id -> osApps.firstOrNull { it.id == id } }.forEach { app ->
                    BarApp(app, app.label, iconSize, running = false, focused = false, onClick = { onApp(app.id) }, onHold = { onApp(app.id) })
                }
                BarDivider(column)
                StatusButton(onControl)
                Box {
                    BarButton(OrionIcons.Notifications, if (attention > 0) "Activity, $attention need you" else "Activity", onActivity)
                    if (attention > 0) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp).background(OrionColors.needsYou, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text("$attention", style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                    }
                }
            }
            if (vertical) Column(Modifier.align(if (edge == Edge.Left) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 8.dp, vertical = 12.dp).heightIn(max = maxHeight - 24.dp).then(panel)
                .verticalScroll(rememberScrollState()).padding(vertical = 10.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { items(true) }
            else Row(Modifier.align(if (edge == Edge.Top) Alignment.TopCenter else Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = maxWidth - 24.dp).then(panel)
                .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(false) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarGroup(members: List<ShellWindow>, size: Dp, focused: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    Column(Modifier.width(size + 22.dp).clip(RoundedCornerShape(12.dp))
        .background(if (focused) Color.White.copy(alpha = .12f) else Color.Transparent)
        .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold, onLongClickLabel = "Split options")
        .semantics(mergeDescendants = true) { contentDescription = "Split: " + members.joinToString(" and ") { windowShort(it) } }
        .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // Two half-size icons on one tile, like a saved split.
        Box(Modifier.size(size).clip(RoundedCornerShape(size * .225f)).background(Color.White.copy(alpha = .14f)).padding(3.dp)) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                members.take(2).forEach { AppGlyph(appFor(it), (size - 8.dp) / 2) }
            }
        }
        Text(members.take(2).joinToString(" + ") { windowShort(it) }, style = OrionType.body.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
            color = Color.White.copy(alpha = .9f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Box(Modifier.size(4.dp).background(Color.White.copy(alpha = .85f), CircleShape))
    }
}

private fun windowShort(w: ShellWindow): String = when (w.type) {
    WindowType.Agent -> w.title.substringAfter(" · ", appFor(w).label)
    WindowType.Terminal -> "Terminal"
    else -> w.displayTitle.substringAfter(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarApp(app: OsApp, label: String, size: Dp, running: Boolean, focused: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    Column(Modifier.width(size + 22.dp).clip(RoundedCornerShape(12.dp))
        .background(if (focused) Color.White.copy(alpha = .12f) else Color.Transparent)
        .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onHold, onLongClickLabel = "Window options")
        .semantics(mergeDescendants = true) { contentDescription = "${app.label}: $label" + if (running) ", open" else "" }
        .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AppGlyph(app, size)
        Text(label, style = OrionType.body.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = .9f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Box(Modifier.size(4.dp).background(if (running) Color.White.copy(alpha = .85f) else Color.Transparent, CircleShape))
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(21.dp), tint = Color.White)
    }
}

@Composable
private fun BarDivider(column: Boolean) {
    Box(Modifier.then(if (column) Modifier.width(32.dp).height(.5.dp) else Modifier.height(32.dp).width(.5.dp))
        .background(Color.White.copy(alpha = .22f)))
}

@Composable
private fun StatusButton(onClick: () -> Unit) {
    val toggles = rememberToggles()
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "Control Center" }.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(OrionIcons.Wifi, null, Modifier.size(18.dp), tint = if (toggles.wifi) Color.White else Color.White.copy(alpha = .35f))
        Icon(OrionIcons.Bluetooth, null, Modifier.size(18.dp), tint = if (toggles.bluetooth) Color.White else Color.White.copy(alpha = .35f))
        if (toggles.battery >= 0) Text("${toggles.battery}%", style = OrionType.body.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
    }
}

// ---------------------------------------------------------------------------------------------
// Control Center

private class Toggles(val context: Context) {
    var wifi by mutableStateOf(false)
    var bluetooth by mutableStateOf(false)
    var torch by mutableStateOf(false)
    var battery by mutableIntStateOf(-1)
    var charging by mutableStateOf(false)
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val camera = context.getSystemService(CameraManager::class.java)
    private val torchId = runCatching {
        camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == torchId) torch = enabled }
    }

    fun refresh() {
        wifi = runCatching { wifiManager.isWifiEnabled }.getOrDefault(false)
        @Suppress("DEPRECATION")
        bluetooth = runCatching { BluetoothAdapter.getDefaultAdapter()?.isEnabled == true }.getOrDefault(false)
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val plugged = status?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = plugged == BatteryManager.BATTERY_STATUS_CHARGING || plugged == BatteryManager.BATTERY_STATUS_FULL
    }

    // Orion targets API 28, where apps may still switch Wi-Fi and Bluetooth. If the system refuses, open its panel.
    @Suppress("DEPRECATION")
    fun toggleWifi() {
        val ok = runCatching { wifiManager.setWifiEnabled(!wifi) }.getOrDefault(false)
        if (!ok) open(Settings.ACTION_WIFI_SETTINGS) else wifi = !wifi
    }

    @Suppress("DEPRECATION", "MissingPermission")
    fun toggleBluetooth() {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val ok = runCatching { if (bluetooth) adapter.disable() else adapter.enable() }.getOrDefault(false)
        if (!ok) open(Settings.ACTION_BLUETOOTH_SETTINGS) else bluetooth = !bluetooth
    }

    fun toggleTorch() {
        val id = torchId ?: return
        runCatching { camera.setTorchMode(id, !torch) }
    }

    val hasTorch get() = torchId != null

    fun open(action: String) {
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun start() { refresh(); runCatching { camera.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper())) } }
    fun stop() { runCatching { camera.unregisterTorchCallback(torchCallback) } }
}

@Composable
private fun rememberToggles(): Toggles {
    val context = LocalContext.current
    val toggles = remember { Toggles(context) }
    DisposableEffect(toggles) { toggles.start(); onDispose { toggles.stop() } }
    LaunchedEffect(toggles) { while (true) { kotlinx.coroutines.delay(3000); toggles.refresh() } }
    return toggles
}

@Composable
private fun ControlCenter(shell: ShellState, store: ShellStore, dismiss: () -> Unit, activity: () -> Unit, settings: () -> Unit) {
    val t = rememberToggles()
    val running = shell.jobs.count { it.active }
    val needs = shell.needsYouCount
    OrionSheet("Control Center", dismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CcToggle(OrionIcons.Wifi, "Wi-Fi", if (t.wifi) "On" else "Off", t.wifi, t::toggleWifi)
                CcToggle(OrionIcons.Bluetooth, "Bluetooth", if (t.bluetooth) "On" else "Off", t.bluetooth, t::toggleBluetooth)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CcTile(OrionIcons.Flashlight, "Flashlight", t.torch, enabled = t.hasTorch, onClick = t::toggleTorch)
                CcTile(OrionIcons.Moon, "Keep awake", shell.keepCpuAwake) { store.setKeepCpuAwake(!shell.keepCpuAwake) }
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).clickable(onClick = activity).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(OrionIcons.Activity, null, Modifier.size(22.dp), tint = if (needs > 0) OrionColors.needsYou else Color.White)
            Column(Modifier.weight(1f)) {
                Text("Activity", style = OrionType.rowTitle.copy(fontSize = 15.sp), color = Color.White)
                Text(listOfNotNull("$running running", if (needs > 0) "$needs need you" else null).joinToString(" · "),
                    style = OrionType.secondary.copy(fontSize = 13.sp))
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (t.battery >= 0) "Battery ${t.battery}%" + if (t.charging) " · Charging" else "" else "Battery",
                Modifier.weight(1f), style = OrionType.rowTitle.copy(fontSize = 15.sp), color = Color.White)
            PillButton("Settings", settings)
        }
    }
}

@Composable
private fun CcToggle(icon: ImageVector, label: String, value: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Switch, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(40.dp).background(if (on) OrionColors.accent else OrionColors.surface3, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = Color.White)
        }
        Column {
            Text(label, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = Color.White, maxLines = 1)
            Text(value, style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1)
        }
    }
}

@Composable
private fun CcTile(icon: ImageVector, label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(20.dp))
        .background(if (on) Color.White else OrionColors.surface2).clickable(enabled = enabled, role = Role.Switch, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$label, ${if (on) "on" else "off"}" }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (on) Color.Black else if (enabled) Color.White else Color.White.copy(alpha = .3f))
        Text(label, style = OrionType.rowTitle.copy(fontSize = 13.sp), color = if (on) Color.Black else Color.White, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Spotlight

@Composable
private fun Spotlight(dismiss: () -> Unit, openApp: (String) -> Unit, folders: () -> List<String>, openFolder: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember { runCatching(folders).getOrDefault(emptyList()) }
    val needle = query.trim()
    val apps = osApps.filter { needle.isEmpty() || it.label.contains(needle, ignoreCase = true) }
    val dirs = all.filter { needle.isEmpty() || it.contains(needle, ignoreCase = true) }.take(8)
    OrionSheet("Search", dismiss, showTitle = false) {
        OrionField(query, { query = it }, "Search apps and folders", focus = true, fill = OrionColors.surface2)
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (apps.isNotEmpty()) SectionHeader("Apps")
            apps.forEach { app ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openApp(app.id) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppGlyph(app, 34.dp)
                    Text(app.label, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 15.sp), color = Color.White)
                    Text("Open", style = OrionType.secondary.copy(fontSize = 13.sp))
                }
            }
            if (dirs.isNotEmpty()) SectionHeader("Folders on Orion")
            dirs.forEach { rel ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openFolder(rel) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(OrionIcons.Folder, null, Modifier.size(30.dp), tint = Color(0xFF36A3FF))
                    Column(Modifier.weight(1f)) {
                        Text(rel.substringAfterLast('/'), style = OrionType.body.copy(fontSize = 15.sp), color = Color.White)
                        Text("~/$rel", style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1)
                    }
                }
            }
            if (apps.isEmpty() && dirs.isEmpty()) Text("No apps or folders match “$needle”.", Modifier.padding(8.dp), style = OrionType.secondary)
        }
    }
}

/** For Files: the folder project id for a Files window's current directory. */
internal fun folderIdFor(projectId: String?, directory: String): String? = when {
    projectId == DRIVE_ID -> if (directory.isEmpty()) DRIVE_ID else FOLDER_PREFIX + directory
    projectId?.startsWith(FOLDER_PREFIX) == true -> FOLDER_PREFIX + listOf(projectId.removePrefix(FOLDER_PREFIX), directory)
        .filter(String::isNotEmpty).joinToString("/")
    else -> projectId
}
