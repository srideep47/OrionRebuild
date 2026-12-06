package com.legion.orion.rebuild.ui.shell

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateValue
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.runtime.LinuxDesktopApp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Orion's workstation desktop: every app sits on the desktop and opens in movable/resizable windows.
 * Edge Taskbar glides from any edge (or stays docked on Desk displays) with Smart Hybrid grouping
 * for 33+ concurrent sessions, inline Quick Toggles, Spotlight Search, and Ask Orion Assistant.
 */

internal data class OsApp(
    val id: String,
    val label: String,
    val top: Color,
    val bottom: Color,
    val icon: ImageVector? = null,
    val drawable: Int? = null,
    val monogram: String? = null,
    val ink: Color = Color.White,
    val iconFile: File? = null,
)

private val Blue = Color(0xFF36A3FF)
private val DeepBlue = Color(0xFF0A6CFF)

internal val osApps = listOf(
    OsApp("files", "Files", Blue, DeepBlue, drawable = R.drawable.os_home_files),
    OsApp("terminal", "Terminal", Color(0xFF3A3A3C), Color(0xFF161618), icon = OrionIcons.Terminal, ink = Color(0xFF30D158)),
    OsApp("editor", "Editor", Color(0xFF7B79F2), Color(0xFF5E5CE6), icon = OrionIcons.Editor),
    OsApp("Claude", "Claude Code", Color(0xFFF0A27F), Color(0xFFD97757), monogram = "CC", ink = Color(0xFF2B1209)),
    OsApp("Codex", "Codex", Color.White, Color(0xFFDADADF), monogram = "CX", ink = Color.Black),
    OsApp("Antigravity", "Antigravity", Color(0xFFA8C7FA), Color(0xFF4285F4), monogram = "AG"),
    OsApp("Gemini", "Gemini", Color(0xFFD7AEFB), Color(0xFF8E5CF7), monogram = "G"),
    OsApp("Grok", "Grok", Color(0xFF4A4A4E), Color(0xFF0B0B0C), monogram = "GB"),
    OsApp("Orion", "Orion Agent", Color(0xFF1E88FF), OrionColors.accentFill, monogram = "O"),
    OsApp("browser", "Browser", Color.White, Color(0xFFE9E9EE), drawable = R.drawable.os_home_browser, ink = Color(0xFF0A84FF)),
    OsApp("git", "Git", Color(0xFFFF9E43), Color(0xFFF05133), icon = OrionIcons.Git),
    OsApp("build", "Build & Run", Color(0xFF4CD9A6), Color(0xFF1D976C), icon = OrionIcons.Build),
    OsApp("linux", "Linux Apps", Color(0xFFFF9A62), Color(0xFFE95420), icon = OrionIcons.LinuxDesktop),
    OsApp("store", "App Store", Blue, DeepBlue, drawable = R.drawable.os_home_store),
    OsApp("activity", "Activity", Color(0xFF5BE27E), Color(0xFF28B446), drawable = R.drawable.os_home_activity),
    OsApp("taskmanager", "Task Manager", Color(0xFF38BDF8), Color(0xFF0284C7), icon = OrionIcons.Activity),
    OsApp("settings", "Settings", Color(0xFF9A9AA0), Color(0xFF5A5A5F), drawable = R.drawable.os_home_settings),
)
private val pinned = listOf("files", "terminal", "editor", "Claude", "Codex", "browser")
private const val WORKBENCH_FOLDER_ID = "workbench_folder"

internal fun ShellWindow.appId(): String = ui[LINUX_APP_ID] ?: when (type) {
    WindowType.Agent -> ui["provider"]?.takeIf { p -> p == "Orion" || Agent.entries.any { it.name == p } } ?: "agents"
    WindowType.Files, WindowType.Projects -> "files"
    WindowType.Editor -> "editor"
    WindowType.Terminal -> "terminal"
    WindowType.Browser, WindowType.Preview -> "browser"
    WindowType.Settings -> "settings"
    WindowType.Desktop, WindowType.Vm -> "linux"
    WindowType.Packages -> "store"
    WindowType.Git -> "git"
    WindowType.Build -> "build"
    WindowType.TaskManager -> "taskmanager"
}

internal fun appFor(window: ShellWindow): OsApp = osApps.firstOrNull { it.id == window.appId() }
    ?: window.ui[LINUX_APP_ID]?.let { linuxAppIcon(it, window.title, window.type == WindowType.Preview) }
    ?: OsApp(window.appId(), window.type.label, Color(0xFF636366), Color(0xFF3A3A3C), icon = window.type.icon())

private fun linuxAppIcon(id: String, name: String, graphical: Boolean, iconFile: File? = null): OsApp =
    OsApp(id, name, Color(0xFF49586F), Color(0xFF252D41),
        icon = if (graphical) OrionIcons.BrowserWindow else OrionIcons.Terminal, iconFile = iconFile)

/** Launches from the desktop and Spotlight; Files and agents can hand a window an app to open in a folder. */
internal val LocalLaunch = staticCompositionLocalOf<LaunchTool?> { null }
internal val LocalDesktopPrefs = staticCompositionLocalOf<DesktopPrefs?> { null }

@Composable
internal fun OrionDesktop(
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    store: ShellStore,
    launch: (WindowType, String?, String?, Boolean) -> Unit,
    onRecover: (ShellJob) -> Unit,
    folders: () -> List<String>,
    openFolder: (String) -> String?,
    linuxApps: List<LinuxDesktopApp>,
    openLinuxApp: (LinuxDesktopApp) -> Unit,
    onCreateProject: () -> Unit = {},
    windowContent: @Composable (ShellWindow) -> Unit,
) {
    val shell by store.state.collectAsStateWithLifecycle()
    val manager = store.windows
    val prefs = rememberDesktopPrefs()

    val baseDensity = LocalDensity.current
    val baseConfig = LocalConfiguration.current
    val rawWidth = baseConfig.screenWidthDp.toFloat()
    val rawHeight = baseConfig.screenHeightDp.toFloat()
    val effectiveScale = when {
        prefs.layoutMode == DeskLayoutMode.Desk -> prefs.deskScale
        prefs.layoutMode == DeskLayoutMode.Auto && rawWidth >= 700f && rawHeight >= 500f -> prefs.deskScale
        else -> 1f
    }
    val scaledDensity = remember(baseDensity, effectiveScale) {
        Density(density = baseDensity.density * effectiveScale, fontScale = baseDensity.fontScale)
    }

    CompositionLocalProvider(LocalDesktopPrefs provides prefs, LocalDensity provides scaledDensity) {
        val workbenchApps = remember(linuxApps, prefs.pinnedWorkbenchIds) {
            linuxApps.filter { it.opensWeb && it.id !in prefs.pinnedWorkbenchIds }
        }
        val visibleLinuxApps = remember(linuxApps, prefs.pinnedWorkbenchIds) {
            linuxApps.filter { !it.opensWeb || it.id in prefs.pinnedWorkbenchIds }
        }
        val apps = remember(visibleLinuxApps, workbenchApps) {
            buildList {
                addAll(osApps)
                visibleLinuxApps.forEach { add(linuxAppIcon(it.id, it.name, it.opensWeb || it.graphical, it.iconFile)) }
                if (workbenchApps.isNotEmpty()) {
                    add(OsApp(WORKBENCH_FOLDER_ID, "Workbench",
                        Color(0xFF3A3D4D), Color(0xFF20232C), icon = OrionIcons.WorkbenchFolder))
                }
            }
        }
        val allSearchableApps = remember(linuxApps) {
            osApps + linuxApps.map { linuxAppIcon(it.id, it.name, it.opensWeb || it.graphical, it.iconFile) }
        }

        var overlay by rememberSaveable { mutableStateOf("") }
        var switcherFilter by rememberSaveable { mutableStateOf("All") }
        var switcherMenuWindow by remember { mutableStateOf<ShellWindow?>(null) }
        var pickerFor by rememberSaveable { mutableStateOf<String?>(null) }
        var barOpen by rememberSaveable { mutableStateOf(false) }

        val holder = rememberSaveableStateHolder()
        var heldIds by remember { mutableStateOf(emptySet<String>()) }
        val ids = shell.windows.map { it.id }.toSet()
        LaunchedEffect(ids) { (heldIds - ids).forEach(holder::removeState); heldIds = ids }

        // Wire overviewRequested from Notifications and KeyBar "Switch window" button directly to the Switcher.
        LaunchedEffect(shell.overviewRequested) {
            if (shell.overviewRequested) {
                switcherFilter = "All"
                overlay = "switcher"
                barOpen = false
                manager.consumeOverviewRequest()
            }
        }

        val keyboardResizedView = rememberKeyboardVisible()
        val keyboardUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0 || keyboardResizedView
        val keyboard = LocalSoftwareKeyboardController.current
        val configuration = LocalConfiguration.current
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
            if (id == WORKBENCH_FOLDER_ID) {
                overlay = "workbench"
                return
            }
            linuxApps.firstOrNull { it.id == id }?.let { openLinuxApp(it); return }
            when (id) {
                "files" -> launch(WindowType.Files, DRIVE_ID, null, false)
                "terminal" -> launch(WindowType.Terminal, DRIVE_ID, null, false)
                "editor" -> launch(WindowType.Editor, DRIVE_ID, null, false)
                "browser" -> launch(WindowType.Browser, null, null, false)
                "git" -> launch(WindowType.Git, DRIVE_ID, null, false)
                "build" -> launch(WindowType.Build, DRIVE_ID, null, false)
                "settings" -> launch(WindowType.Settings, null, null, false)
                "linux" -> launch(WindowType.Desktop, null, null, false)
                "Orion" -> launch(WindowType.Agent, DRIVE_ID, "Orion", false)
                "store" -> overlay = "store"
                "activity" -> overlay = "activity"
                "taskmanager" -> launch(WindowType.TaskManager, null, null, false)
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

        fun pairWindows(primary: ShellWindow, partner: ShellWindow, primaryMode: String = "left") {
            val other = if (primaryMode == "left") "right" else "left"
            val group = if (groupOf(primary).any { it.id == partner.id }) primary.ui.getValue("group")
            else "g" + primary.id.take(8)
            val ratio = primary.ui["splitShare"]?.takeIf { it.isNotBlank() } ?: ".5"
            (groupOf(primary) + groupOf(partner)).distinctBy { it.id }
                .filter { it.id != primary.id && it.id != partner.id }
                .forEach { manager.saveUi(it.id, mapOf("group" to "")) }
            manager.saveUi(partner.id, mapOf("mode" to other, "group" to group, "splitShare" to ratio))
            manager.saveUi(primary.id, mapOf("mode" to primaryMode, "group" to group, "splitShare" to ratio))
            manager.focus(partner.id)
            manager.focus(primary.id)
        }

        /** Jump straight into an error log or approval card beside the active Agent in the same project. */
        fun openJobBesideAgent(job: ShellJob) {
            overlay = ""; barOpen = false
            val targetWin = shell.windows.firstOrNull { it.id == job.windowId && it.open }
            val agentWin = shell.windows.firstOrNull {
                it.open && it.type == WindowType.Agent && it.id != job.windowId && it.projectId == job.projectId
            } ?: shell.windows.firstOrNull { it.open && it.type == WindowType.Agent && it.id != job.windowId }
            manager.openJob(job.id, jump = true)
            if (targetWin != null && agentWin != null) {
                pairWindows(targetWin, agentWin, "left")
            }
        }

        val launcher: LaunchTool = { type, pid, provider, background ->
            overlay = ""; barOpen = false; launch(type, pid, provider, background)
        }

        val glassBackdrop = rememberGlassBackdrop()

        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                ev.isMetaPressed && ev.key == Key.Spacebar -> { overlay = "search"; true }
                ev.isMetaPressed && ev.key == Key.A -> { overlay = "assistant"; true }
                ev.isAltPressed && ev.key == Key.Tab -> { switcherFilter = "All"; overlay = "switcher"; true }
                ev.isMetaPressed && ev.key == Key.W && active != null -> { closeWindow(active); true }
                ev.isMetaPressed && ev.key == Key.M && active != null -> { minimize(active); true }
                ev.isMetaPressed && ev.key == Key.N && active != null -> { openApp(active.appId()); true }
                ev.isMetaPressed && active != null && ev.key == Key.DirectionUp -> {
                    if (groupOf(active).size > 1) ungroup(active)
                    manager.saveUi(active.id, mapOf("mode" to "max")); true
                }
                ev.isMetaPressed && active != null && ev.key == Key.DirectionDown -> {
                    if (groupOf(active).size > 1) ungroup(active)
                    manager.saveUi(active.id, mapOf("mode" to "float")); true
                }
                ev.isMetaPressed && active != null && ev.key == Key.DirectionLeft -> {
                    val partner = visible.firstOrNull { it.id != active.id } ?: shell.windows.firstOrNull { it.open && it.id != active.id }
                    if (partner != null) pairWindows(active, partner, "left")
                    true
                }
                ev.isMetaPressed && active != null && ev.key == Key.DirectionRight -> {
                    val partner = visible.firstOrNull { it.id != active.id } ?: shell.windows.firstOrNull { it.open && it.id != active.id }
                    if (partner != null) pairWindows(active, partner, "right")
                    true
                }
                else -> false
            }
        }) {
            val area = DesktopArea(
                width = maxWidth.value,
                height = maxHeight.value,
                forceDesk = prefs.layoutMode == DeskLayoutMode.Desk,
            )
            val compact = when (prefs.layoutMode) {
                DeskLayoutMode.Phone -> true
                DeskLayoutMode.Desk -> false
                DeskLayoutMode.Auto -> area.compact
            }
            val landscapePhone = prefs.layoutMode == DeskLayoutMode.Auto && area.width >= 600f && area.height < 480f
            val topBarVisible = !compact && !landscapePhone && area.height >= 360f
            val dockVisible = !compact && !landscapePhone && prefs.dockPinned && !keyboardUp && area.height >= 460f
            LaunchedEffect(dockVisible) { if (dockVisible) barOpen = false }
            var dockHeightPx by remember { mutableIntStateOf(0) }
            val deskTopInset = if (topBarVisible) 34f else 0f
            val deskBottomInset = if (dockVisible) with(LocalDensity.current) { dockHeightPx.toDp().value } else 0f
            val windowArea = area.copy(height = (area.height - deskTopInset - deskBottomInset).coerceAtLeast(0f))

            val stacked = if (configuration.screenWidthDp > 0 && configuration.screenHeightDp > 0)
                configuration.screenHeightDp > configuration.screenWidthDp else windowArea.stacked

            val splitStarts = shell.windows.filter { it.open && it.ui["mode"] == "left" }
                .mapNotNull { w -> w.ui["group"]?.takeIf(String::isNotEmpty)?.let { it to w } }.toMap()

            // Blurred backdrop wraps ONLY wallpaper + Desktop icons/widgets so sibling GlassSurface
            // layers (PhoneDesktopHeader, DeskTopMenuBar, EdgeBar, DeskPinnedDock) never self-reference.
            Box(Modifier.fillMaxSize().glassBackdrop(glassBackdrop)) {
                HomeWallpaper(Modifier.matchParentSize())

                Column(Modifier.fillMaxSize()) {
                    if (!compact) Spacer(Modifier.height(deskTopInset.dp))
                    else Spacer(Modifier.height(60.dp))
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (!compact && prefs.showWidgets && windowArea.width >= 420f) {
                            val railWidth = if (windowArea.width < 540f) 156.dp else 216.dp
                            DeskWidgetsRail(shell, state, prefs, Modifier.width(railWidth).fillMaxHeight().padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
                                onOpenActivity = { overlay = "activity" })
                        }
                        DesktopIcons(
                            area = windowArea,
                            shell = shell,
                            apps = apps,
                            open = ::openApp,
                            restart = onRecover,
                            review = { overlay = "activity" },
                            dismissAll = { manager.dismissAllInterrupted() },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    if (dockVisible) Spacer(Modifier.height(deskBottomInset.dp))
                }
            }

            if (compact) {
                PhoneDesktopHeader(
                    backdrop = glassBackdrop,
                    shell = shell,
                    prefs = prefs,
                    attention = attention,
                    onFiles = { openApp("files") },
                    onAssistant = { overlay = "assistant" },
                    onWindows = { switcherFilter = "All"; overlay = "switcher" },
                    onActivity = { overlay = "activity" },
                )
            }

            // Window layer renders cleanly above the Desktop wallpaper & Phone header.
            Box(Modifier.fillMaxSize().padding(top = deskTopInset.dp, bottom = deskBottomInset.dp).clipToBounds()) {
                    val fullScreenIndex = visible.indexOfFirst { it.desktopMode(compact) == "max" }
                    val onScreen = if (fullScreenIndex < 0) visible else visible.take(fullScreenIndex + 1)
                    val onScreenIds = onScreen.mapTo(mutableSetOf()) { it.id }
                    val visibleIds = visible.mapTo(mutableSetOf()) { it.id }
                    val coverId = visible.getOrNull(fullScreenIndex)?.id
                    var coverSettled by remember(coverId) { mutableStateOf(false) }
                    var previousFrames by remember { mutableStateOf(emptyList<ShellWindow>()) }
                    val underlay = if (coverId != null && !coverSettled) previousFrames.firstOrNull {
                        it.id in visibleIds && it.id !in onScreenIds
                    } else null
                    val exiting = previousFrames.filter { it.id !in visibleIds }.take(2)
                    val frames = exiting + onScreen + listOfNotNull(underlay)
                    SideEffect { if (previousFrames != frames) previousFrames = frames }

                    val team = active?.let(::groupOf).orEmpty()
                    val splitStart = team.firstOrNull { it.ui["mode"] == "left" }
                        ?.takeIf { team.size == 2 && team.all { member -> onScreen.any { it.id == member.id } } }
                    val keyboardSplit = splitStart != null && keyboardUp && (stacked || windowArea.height < 180f)
                    val selectedGroup = splitStart?.ui?.get("group")
                    var draggingSplit by remember(selectedGroup) { mutableStateOf<Float?>(null) }
                    fun shareFor(w: ShellWindow): Float {
                        val group = w.ui["group"]
                        val stored = splitStarts[group]?.ui?.get("splitShare")?.toFloatOrNull() ?: .5f
                        return windowArea.splitShare(stacked, if (group == selectedGroup) draggingSplit ?: stored else stored)
                    }

                    val returnTargetTitle = shell.returnPoint?.let { pt ->
                        shell.windows.firstOrNull { it.id == pt.windowId }?.displayTitle
                    }

                    frames.asReversed().forEach { w ->
                        key(w.id) {
                            val interactive = w.id in onScreenIds
                            val shown = interactive || w.id == underlay?.id
                            val inKeyboardSplit = keyboardSplit && team.any { it.id == w.id }
                            val focused = w.id == active?.id
                            val returnChip = returnTargetTitle?.takeIf { shell.returnPoint?.windowId != w.id }
                            WindowFrame(
                                w = w,
                                shown = shown,
                                interactive = interactive,
                                covering = w.id == coverId,
                                active = focused,
                                area = windowArea,
                                stacked = stacked,
                                splitShare = shareFor(w),
                                keyboardBounds = if (inKeyboardSplit)
                                    windowArea.keyboardTile(first = w.id == splitStart?.id, focused = focused) else null,
                                title = windowTitle(w, state),
                                job = shell.jobFor(w),
                                returnChip = returnChip,
                                onReturn = { manager.returnToPoint() },
                                isSplit = groupOf(w).size > 1,
                                openCandidates = shell.windows.filter { it.open && it.id != w.id },
                                onSettled = { displayed ->
                                    if (!displayed) previousFrames = previousFrames.filterNot { it.id == w.id }
                                    else if (w.id == coverId) coverSettled = true
                                },
                                onFocus = { if (shell.activeId != w.id) manager.focus(w.id) },
                                onExpandPane = {
                                    keyboard?.hide()
                                    manager.focus(w.id)
                                },
                                onClose = { closeWindow(w) },
                                onMinimize = { minimize(w) },
                                onMode = { mode ->
                                    val other = if (mode == "left") "right" else if (mode == "right") "left" else null
                                    val partner = if (other != null) groupOf(w).firstOrNull { it.id != w.id }
                                        ?: visible.firstOrNull { it.id != w.id }
                                        ?: shell.windows.firstOrNull { it.open && it.id != w.id } else null
                                    if (other != null && partner != null) {
                                        pairWindows(w, partner, mode)
                                    } else {
                                        if (groupOf(w).size > 1) ungroup(w)
                                        manager.saveUi(w.id, mapOf("mode" to mode))
                                    }
                                    manager.focus(w.id)
                                },
                                onSwapSplit = {
                                    val pair = groupOf(w)
                                    if (pair.size == 2) {
                                        val m0 = pair[0].ui["mode"] ?: "left"
                                        val m1 = if (m0 == "left") "right" else "left"
                                        manager.saveUi(pair[0].id, mapOf("mode" to m1))
                                        manager.saveUi(pair[1].id, mapOf("mode" to m0))
                                    }
                                },
                                onOpenBesidePartner = { partner ->
                                    pairWindows(w, partner, "left")
                                },
                                onOpenBesideNewApp = { type ->
                                    val created = store.windows.open(type, w.projectId ?: DRIVE_ID, type.label)
                                    pairWindows(w, created, "left")
                                },
                                onBounds = { manager.saveUi(w.id, it) },
                                onNewWindow = { openApp(w.appId()) },
                                onWindows = { switcherFilter = "All"; overlay = "switcher" },
                                openWindowCount = shell.openWindows.size,
                            ) {
                                holder.SaveableStateProvider(w.id) {
                                    val openBeside by rememberUpdatedState<(WindowType) -> Unit> { type ->
                                        val projectId = w.projectId ?: DRIVE_ID
                                        val companion = shell.windows.firstOrNull { it.open && it.id != w.id &&
                                            it.type == type && it.projectId == projectId && type != WindowType.Terminal }
                                            ?: manager.open(type, projectId, background = true)
                                        pairWindows(w, companion)
                                    }
                                    val actions = remember(w.id, w.projectId) {
                                        ProjectActions(pickAgent = { pickerFor = w.projectId }, openBeside = { openBeside(it) })
                                    }
                                    CompositionLocalProvider(LocalProjectFrame provides true, LocalProjectActions provides actions,
                                        LocalLaunch provides launcher) { windowContent(w) }
                                }
                            }
                        }
                    }

                    if (splitStart != null && !keyboardUp) {
                        DesktopSplitHandle(windowArea, stacked, shareFor(splitStart),
                            onDrag = { draggingSplit = it },
                            onSave = { fraction ->
                                manager.saveUi(splitStart.id, mapOf("splitShare" to fraction.toString()))
                                draggingSplit = null
                            })
                    }
            }

            if (topBarVisible) {
                DeskTopMenuBar(
                    backdrop = glassBackdrop,
                    shell = shell,
                    activeTitle = active?.let { windowTitle(it, state) } ?: "Desktop",
                    prefs = prefs,
                    onShowDesktop = { manager.minimizeAll() },
                    onSwitcher = { switcherFilter = "All"; overlay = "switcher" },
                    onAssistant = { overlay = "assistant" },
                    onSearch = { overlay = "search" },
                    onActivity = { overlay = "activity" },
                )
            }

            if (!keyboardUp) {
                if (dockVisible) {
                    DeskPinnedDock(
                        backdrop = glassBackdrop,
                        shell = shell,
                        active = active,
                        attention = attention,
                        prefs = prefs,
                        groups = ::groupOf,
                        onSearch = { overlay = "search" },
                        onAssistant = { overlay = "assistant" },
                        onDesktop = { manager.minimizeAll() },
                        onSwitcher = { filter -> switcherFilter = filter; overlay = "switcher" },
                        onWindow = { members ->
                            val shown = members.all { it.ui["min"] != "1" } && members.any { it.id == active?.id }
                            if (shown) members.forEach { manager.minimize(it.id) } else showGroup(members)
                        },
                        onApp = ::openApp,
                        onClose = { members -> members.forEach(::closeWindow) },
                        onControl = { overlay = "control" },
                        onActivity = { overlay = "activity" },
                        onReturn = { manager.returnToPoint() },
                        modifier = Modifier.onSizeChanged { dockHeightPx = it.height },
                    )
                } else {
                    EdgeBar(
                        backdrop = glassBackdrop,
                        shell = shell,
                        active = active,
                        open = barOpen,
                        setOpen = { barOpen = it },
                        compact = compact,
                        attention = attention,
                        onSearch = { barOpen = false; overlay = "search" },
                        onAssistant = { barOpen = false; overlay = "assistant" },
                        onDesktop = { barOpen = false; manager.minimizeAll() },
                        onSwitcher = { filter -> barOpen = false; switcherFilter = filter; overlay = "switcher" },
                        onWindow = { members ->
                            val shown = members.all { it.ui["min"] != "1" } && members.any { it.id == active?.id }
                            if (shown) { barOpen = false; members.forEach { manager.minimize(it.id) } } else showGroup(members)
                        },
                        groups = ::groupOf,
                        onApp = ::openApp,
                        onClose = { members -> members.forEach(::closeWindow) },
                        onControl = { barOpen = false; overlay = "control" },
                        onActivity = { barOpen = false; overlay = "activity" },
                        onReturn = { barOpen = false; manager.returnToPoint() },
                    )
                }
            }
        }

        when (overlay) {
            "search" -> Spotlight(
                dismiss = { overlay = "" },
                allApps = allSearchableApps,
                openWindows = shell.openWindows,
                focusWindow = ::focus,
                openApp = ::openApp,
                folders = folders,
                openFolder = { rel ->
                    overlay = ""
                    openFolder(rel)?.let { launch(WindowType.Files, it, null, false) }
                },
                askOrion = { overlay = "assistant" },
            )
            "assistant" -> SystemAssistantSheet(
                shell = shell,
                state = state,
                model = model,
                prefs = prefs,
                openApp = ::openApp,
                openFolderRel = { rel ->
                    overlay = ""
                    openFolder(rel)?.let { launch(WindowType.Files, it, null, false) }
                },
                showDesktop = { manager.minimizeAll() },
                openSwitcher = { switcherFilter = "All"; overlay = "switcher" },
                openActivity = { overlay = "activity" },
                openControl = { overlay = "control" },
                openNewProject = { overlay = ""; onCreateProject() },
                closeActiveWindow = { active?.let { closeWindow(it); true } ?: false },
                stopAllJobs = {
                    val live = shell.jobs.filter { it.active }
                    live.forEach { store.jobs.stop(it.id) }
                    live.size
                },
                dismiss = { overlay = "" },
            )
            "workbench" -> WorkbenchFolderSheet(
                workbenchApps = workbenchApps,
                prefs = prefs,
                onOpen = { app -> overlay = ""; openLinuxApp(app) },
                dismiss = { overlay = "" },
            )
            "control" -> ControlCenter(shell, store, prefs, { overlay = "" }, { overlay = "activity" }, { openApp("taskmanager") }, { openApp("settings") })
            "activity" -> ActivitySheet(
                shell = shell,
                projects = state.projects,
                initial = 0,
                dismiss = { overlay = "" },
                show = { job -> overlay = ""; manager.openJob(job.id) },
                openBesideAgent = ::openJobBesideAgent,
                respond = { job, response -> job.requestId?.let { store.jobs.respond(job.id, response, it) } },
                onReturn = { overlay = ""; manager.returnToPoint() },
                restart = onRecover,
                dismissAllInterrupted = { manager.dismissAllInterrupted() },
            )
            "store" -> OrionAppStoreSheet(
                shell = shell,
                state = state,
                model = model,
                linuxApps = linuxApps,
                onOpenLinuxApp = openLinuxApp,
                onOpenTool = { type, pid, provider -> launch(type, pid, provider, false) },
                onOpenOrionAgent = { openApp("Orion") },
                dismiss = { overlay = "" },
            )
            "switcher" -> Box(Modifier.fillMaxSize()) {
                ShellOverview(
                    shell = shell,
                    projects = state.projects,
                    sessions = state.sessions,
                    chatForWindow = model::chat,
                    focusSearch = false,
                    open = { w -> focus(w) },
                    menu = { w -> switcherMenuWindow = w },
                    closeWindow = { w -> closeWindow(w) },
                    closeMany = { ids -> manager.closeMany(ids) },
                    launch = { overlay = "search" },
                    done = { overlay = "" },
                    readJobLog = model::jobLog,
                    initialFilter = switcherFilter,
                    onReturn = { overlay = ""; manager.returnToPoint() },
                )
            }
        }

        switcherMenuWindow?.let { w ->
            OrionSheet(w.displayTitle, { switcherMenuWindow = null }, subtitle = "Window actions") {
                ListCard(color = OrionColors.surface2) {
                    OrionRow("Bring to front", onClick = { switcherMenuWindow = null; focus(w) }, divider = true)
                    if (active != null && active.id != w.id) {
                        OrionRow("Open beside ${active.displayTitle}", divider = true,
                            onClick = { switcherMenuWindow = null; overlay = ""; pairWindows(active, w, "left") })
                    }
                    OrionRow(if (w.pinned) "Unpin" else "Pin", divider = true, onClick = { manager.pin(w.id); switcherMenuWindow = null })
                    OrionRow("Minimize", divider = true, onClick = { minimize(w); switcherMenuWindow = null })
                    OrionRow("Close window", onClick = { closeWindow(w); switcherMenuWindow = null })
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
}

private fun windowTitle(w: ShellWindow, state: WorkspaceUiState): String {
    if (w.ui.containsKey(LINUX_APP_ID)) return w.displayTitle
    val folder = w.projectId?.takeIf { it != DRIVE_ID }?.let { state.projects.nameOf(it) }
    return when (w.type) {
        WindowType.Terminal -> listOfNotNull("Terminal", folder).joinToString(" — ")
        WindowType.Agent -> if (w.ui["provider"] == "Orion") "Orion Agent"
            else if (w.projectId == null) appFor(w).label
            else w.title.replace(" · ", " — ")
        WindowType.Files -> w.displayTitle.removePrefix("Files · ").let { if (it == "Files") "Files" else "Files — $it" }
        WindowType.Editor -> w.ui["document"]?.substringAfterLast('/')?.let { doc ->
            listOfNotNull(doc, folder).joinToString(" — ")
        } ?: listOfNotNull("Editor", folder).joinToString(" — ")
        else -> w.displayTitle
    }
}

// ---------------------------------------------------------------------------------------------
// Desktop bars, widgets & icon grid

@Composable
private fun PhoneDesktopHeader(
    backdrop: GlassBackdrop,
    shell: ShellState,
    prefs: DesktopPrefs,
    attention: Int,
    onFiles: () -> Unit,
    onAssistant: () -> Unit,
    onWindows: () -> Unit,
    onActivity: () -> Unit,
) {
    val openCount = shell.openWindows.size
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlassSurface(
            modifier = Modifier.height(44.dp).clickable(role = Role.Button, onClick = onFiles),
            backdrop = backdrop,
            shape = OrionShapes.pill,
        ) {
            Row(Modifier.fillMaxHeight().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(OrionIcons.Folder, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                Text("Orion (C:)", style = OrionType.rowTitle.copy(fontSize = 13.sp), color = OrionColors.label, softWrap = false)
            }
        }
        GlassSurface(
            modifier = Modifier.weight(1f).height(44.dp).clickable(role = Role.Button, onClick = onAssistant),
            backdrop = backdrop,
            shape = OrionShapes.pill,
        ) {
            Row(Modifier.fillMaxHeight().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistantOrb(22)
                Text("Ask Orion", style = OrionType.body.copy(fontSize = 13.sp), color = OrionColors.secondaryLabel,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
        if (prefs.layoutMode == DeskLayoutMode.Desk) {
            Box(Modifier.height(44.dp).clip(OrionShapes.pill).background(OrionColors.accentFill)
                .clickable { prefs.updateLayoutMode(DeskLayoutMode.Auto) }.padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center) {
                Text("Desk ${(prefs.deskScale * 100).roundToInt()}%", style = OrionType.rowTitle.copy(fontSize = 12.sp), color = Color.White)
            }
        }
        GlassSurface(
            modifier = Modifier.height(44.dp).clickable(role = Role.Button, onClick = onWindows)
                .semantics { contentDescription = if (openCount > 0) "Windows, $openCount open" else "Windows" },
            backdrop = backdrop,
            shape = OrionShapes.pill,
        ) {
            Row(Modifier.fillMaxHeight().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(OrionIcons.Overview, null, Modifier.size(16.dp), tint = OrionColors.label)
                if (openCount > 0) {
                    Text("$openCount", style = OrionType.rowTitle.copy(fontSize = 12.5.sp), color = OrionColors.label, softWrap = false)
                }
            }
        }
        Box {
            GlassSurface(
                modifier = Modifier.size(44.dp).clickable(role = Role.Button, onClick = onActivity)
                    .semantics { contentDescription = if (attention > 0) "Activity, $attention need you" else "Activity" },
                backdrop = backdrop,
                shape = CircleShape,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.Notifications, null, Modifier.size(19.dp),
                        tint = if (attention > 0) OrionColors.needsYou else OrionColors.label)
                }
            }
            if (attention > 0) Box(
                Modifier.align(Alignment.TopEnd).size(18.dp).background(OrionColors.needsYou, CircleShape)
                    .border(1.5.dp, Color.Black, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$attention", style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.Black)
            }
        }
    }
}

@Composable
private fun DeskTopMenuBar(
    backdrop: GlassBackdrop,
    shell: ShellState,
    activeTitle: String,
    prefs: DesktopPrefs,
    onShowDesktop: () -> Unit,
    onSwitcher: () -> Unit,
    onAssistant: () -> Unit,
    onSearch: () -> Unit,
    onActivity: () -> Unit,
) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            kotlinx.coroutines.delay(15_000)
        }
    }
    val telemetry = remember(shell.jobs.size) { readSystemTelemetry(context) }
    val attention = shell.attention.size
    val scales = listOf(1f, 1.15f, 1.25f, 1.5f)
    GlassSurface(
        modifier = Modifier.fillMaxWidth().height(34.dp),
        backdrop = backdrop,
        shape = RoundedCornerShape(0.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val narrow = maxWidth < 540.dp
            val showBrand = maxWidth >= 260.dp
            Row(
                Modifier.fillMaxSize().then(if (narrow) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = if (narrow) 8.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (narrow) 8.dp else 12.dp),
            ) {
                AssistantOrb(16)
                if (showBrand) {
                    Text("Orion", style = OrionType.rowTitle.copy(fontSize = 13.sp), color = OrionColors.label, maxLines = 1, softWrap = false)
                }
                if (!narrow) {
                    Text(activeTitle, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)
                }
                Text(if (narrow) "Desk" else "Desktop", Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onShowDesktop)
                    .padding(horizontal = if (narrow) 5.dp else 8.dp, vertical = 4.dp),
                    style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.label), maxLines = 1, softWrap = false)
                Text(if (narrow) "All (${shell.openWindows.size})" else "Windows (${shell.openWindows.size})",
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onSwitcher)
                        .padding(horizontal = if (narrow) 5.dp else 8.dp, vertical = 4.dp),
                    style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.label), maxLines = 1, softWrap = false)
                Box(Modifier.clip(OrionShapes.pill).background(OrionColors.accentFill)
                    .clickable {
                        val idx = scales.indexOfFirst { abs(it - prefs.deskScale) < 0.05f }
                        prefs.updateDeskScale(scales[(idx + 1) % scales.size])
                    }.padding(horizontal = if (narrow) 7.dp else 9.dp, vertical = 3.dp)) {
                    Text(if (narrow) "${(prefs.deskScale * 100).roundToInt()}%" else "Desk ${(prefs.deskScale * 100).roundToInt()}%",
                        style = OrionType.rowTitle.copy(fontSize = 11.5.sp), color = Color.White, maxLines = 1, softWrap = false)
                }
                Text(if (narrow) "Ask" else "Ask Orion", Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onAssistant)
                    .padding(horizontal = if (narrow) 4.dp else 6.dp, vertical = 4.dp),
                    style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.accentText, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, softWrap = false)
                Icon(OrionIcons.Search, "Search", Modifier.size(16.dp).clickable(onClick = onSearch), tint = OrionColors.label)
                if (attention > 0) {
                    Box(Modifier.clip(OrionShapes.pill).background(OrionColors.needsYou).clickable(onClick = onActivity)
                        .padding(horizontal = 7.dp, vertical = 2.dp)) {
                        Text("$attention", style = OrionType.rowTitle.copy(fontSize = 11.sp), color = Color.Black, maxLines = 1, softWrap = false)
                    }
                }
                if (telemetry.batteryPct >= 0) {
                    Text("${telemetry.batteryPct}%", style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.label),
                        maxLines = 1, softWrap = false)
                }
                Text(clock, style = OrionType.rowTitle.copy(fontSize = 12.5.sp), color = OrionColors.label, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun DeskWidgetsRail(
    shell: ShellState,
    state: WorkspaceUiState,
    prefs: DesktopPrefs,
    modifier: Modifier,
    onOpenActivity: () -> Unit,
) {
    val context = LocalContext.current
    var telemetry by remember { mutableStateOf(readSystemTelemetry(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            telemetry = readSystemTelemetry(context)
            kotlinx.coroutines.delay(5_000)
        }
    }
    val agents = shell.jobs.filter { it.kind == JobKind.Agent && it.active }
    val builds = shell.jobs.filter { (it.kind == JobKind.Build || it.kind == JobKind.Server) && (it.active || it.state == OrionJobState.Failed) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ListCard(color = OrionColors.surface1.copy(alpha = .86f)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("AGENTS · ${agents.size}", style = OrionType.section)
                if (agents.isEmpty()) Text("No active agent turns", style = OrionType.secondary.copy(fontSize = 12.5.sp))
                agents.take(4).forEach { job ->
                    Row(Modifier.fillMaxWidth().clickable(onClick = onOpenActivity),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusGlyph(job.state, size = 13.dp)
                        Text(job.title.removeSuffix(" CLI"), Modifier.weight(1f),
                            style = OrionType.body.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        ListCard(color = OrionColors.surface1.copy(alpha = .86f)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SYSTEM", style = OrionType.section)
                Text("${telemetry.usedRamGb} / ${telemetry.totalRamGb} RAM", style = OrionType.rowTitle.copy(fontSize = 13.sp))
                Text("${telemetry.cores} cores · ${telemetry.freeStorageGb} free", style = OrionType.secondary.copy(fontSize = 12.sp))
                Text(state.setup + (telemetry.thermalLabel?.let { " · $it" }.orEmpty()),
                    style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 2)
            }
        }
        if (builds.isNotEmpty()) ListCard(color = OrionColors.surface1.copy(alpha = .86f)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("BUILDS & SERVERS", style = OrionType.section)
                builds.take(3).forEach { job ->
                    Row(Modifier.fillMaxWidth().clickable(onClick = onOpenActivity),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusGlyph(job.state, size = 13.dp)
                        Text(job.title, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 12.5.sp), maxLines = 1)
                    }
                }
            }
        }
        PillButton("Hide widgets", { prefs.updateShowWidgets(false) }, style = PillStyle.Plain)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun DesktopIcons(
    area: DesktopArea,
    shell: ShellState,
    apps: List<OsApp>,
    open: (String) -> Unit,
    restart: (ShellJob) -> Unit,
    review: () -> Unit,
    dismissAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lost = shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen }
    val safeRestart = remember(lost) { lost.filter { it.restartable } }
    val icon = area.iconSize.dp

    // Surface attention/failed badges directly on each app squircle so problems stand out at a glance.
    val badgeMap = remember(shell.jobs, shell.windows) {
        val out = mutableMapOf<String, Pair<Color, Int>>()
        val counts = mutableMapOf<String, MutableList<OrionJobState>>()
        for (job in shell.jobs) {
            if (job.unresolved) {
                val appId = shell.windows.firstOrNull { it.id == job.windowId }?.appId()
                    ?: job.details["provider"]
                    ?: when (job.kind) {
                        JobKind.Build -> "build"
                        JobKind.Terminal -> "terminal"
                        JobKind.Agent -> "Claude"
                        else -> "activity"
                    }
                counts.getOrPut(appId) { mutableListOf() }.add(job.state)
            }
        }
        counts.forEach { (id, states) ->
            val color = if (OrionJobState.Failed in states) OrionColors.failed else OrionColors.needsYou
            out[id] = color to states.size
        }
        val att = shell.attention.size
        if (att > 0) out["activity"] = OrionColors.needsYou to att
        out
    }

    LazyVerticalGrid(
        GridCells.Adaptive(icon + (22f + (area.width / 80f).coerceAtMost(12f)).dp),
        modifier, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy((area.iconSize / 4.2f).dp),
    ) {
        if (lost.isNotEmpty()) item(key = "interrupted", span = { GridItemSpan(maxLineSpan) }) {
            BoxWithConstraints(Modifier.padding(horizontal = 8.dp).widthIn(max = 850.dp).fillMaxWidth()) {
                val singleRow = maxWidth >= 480.dp
                FlowRow(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)).background(Color(0xFF2C2C2E).copy(alpha = .86f))
                        .border(0.5.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        if (lost.size == 1) "1 stopped when Orion closed" else "${lost.size} stopped when Orion closed",
                        (if (singleRow) Modifier.weight(1f) else Modifier.fillMaxWidth())
                            .align(Alignment.CenterVertically),
                        style = OrionType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium), color = Color.White,
                    )
                    if (safeRestart.isNotEmpty()) {
                        PillButton("Restart ${safeRestart.size}", { safeRestart.forEach(restart) }, style = PillStyle.Primary)
                    }
                    PillButton("Review", review)
                    PillButton("Dismiss", dismissAll)
                }
            }
        }
        items(apps, key = { it.id }) { app ->
            val badge = badgeMap[app.id]
            Column(
                Modifier.animateItem(OrionMotion.enter(160), OrionMotion.move(), OrionMotion.exit(120))
                    .clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { open(app.id) }
                    .semantics(mergeDescendants = true) { contentDescription = app.label }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    AppGlyph(app, icon)
                    if (badge != null) {
                        Box(
                            Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).height(18.dp).widthIn(min = 18.dp)
                                .background(badge.first, CircleShape).border(1.5.dp, Color.Black, CircleShape).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (badge.first == OrionColors.failed) "!" else "${badge.second}",
                                style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                color = if (badge.first == OrionColors.failed) Color.White else Color.Black)
                        }
                    }
                }
                Text(
                    app.label,
                    style = OrionType.body.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = .65f), blurRadius = 4f),
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun AppGlyph(app: OsApp, size: Dp) {
    val iconFile = app.iconFile
    val bitmap = if (iconFile != null) {
        var image by remember(iconFile) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(iconFile) {
            image = withContext(Dispatchers.IO) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(iconFile.path, bounds)
                val dimension = maxOf(bounds.outWidth, bounds.outHeight)
                if (dimension !in 1..8192) null else {
                    val sample = BitmapFactory.Options().apply {
                        inSampleSize = Integer.highestOneBit((dimension / 192).coerceAtLeast(1))
                    }
                    BitmapFactory.decodeFile(iconFile.path, sample)?.asImageBitmap()
                }
            }
        }
        image
    } else null
    val shape = RoundedCornerShape(size * .225f)
    Box(
        Modifier.size(size).shadow(4.dp, shape)
            .background(Brush.verticalGradient(listOf(app.top, app.bottom)), shape)
            .border(0.5.dp, Color.White.copy(alpha = .18f), shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(bitmap, null, Modifier.size(size * .81f))
            app.drawable != null -> Icon(painterResource(app.drawable), null, Modifier.size(size * .52f), tint = app.ink)
            app.icon != null -> Icon(app.icon, null, Modifier.size(size * .5f), tint = app.ink)
            else -> Text(app.monogram.orEmpty(), style = OrionType.rowTitle.copy(fontSize = (size.value * .32f).sp, fontWeight = FontWeight.Bold),
                color = app.ink)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Windows & Chrome

private fun ShellWindow.desktopMode(compact: Boolean): String = ui["mode"] ?: if (compact) "max" else "float"

private val DesktopBoundsVector = TwoWayConverter<DesktopBounds, AnimationVector4D>(
    { AnimationVector4D(it.x, it.y, it.width, it.height) },
    { DesktopBounds(it.v1, it.v2, it.v3, it.v4) },
)

@Composable
private fun DesktopSplitHandle(
    area: DesktopArea, stacked: Boolean, share: Float, onDrag: (Float) -> Unit, onSave: (Float) -> Unit,
) {
    val minimum = area.minimumShare(stacked)
    if (minimum >= .5f) return
    val density = LocalDensity.current
    val span = if (stacked) area.height else area.width
    val spanPx = with(density) { span.dp.toPx() }
    var dragValue by remember(stacked) { mutableFloatStateOf(share) }
    val drag = rememberDraggableState { delta ->
        dragValue = area.splitShare(stacked, dragValue + delta / spanPx)
        onDrag(dragValue)
    }
    val thickness = 16.dp
    val position = with(density) { (span.dp * share - thickness / 2).roundToPx() }
    val size = if (stacked) Modifier.fillMaxWidth().height(thickness) else Modifier.width(thickness).fillMaxHeight()
    Box(
        Modifier.absoluteOffset { if (stacked) IntOffset(0, position) else IntOffset(position, 0) }
            .then(size)
            .draggable(drag, if (stacked) Orientation.Vertical else Orientation.Horizontal,
                onDragStarted = { dragValue = share }, onDragStopped = { onSave(dragValue) })
            .semantics {
                contentDescription = "Resize split"
                progressBarRangeInfo = ProgressBarRangeInfo(share, minimum..(1f - minimum))
                setProgress { onSave(area.splitShare(stacked, it)); true }
                customActions = listOf(CustomAccessibilityAction("Equal panes") { onSave(.5f); true })
            },
        contentAlignment = Alignment.Center,
    ) {
        val grip = if (stacked) Modifier.size(40.dp, 4.dp) else Modifier.size(4.dp, 40.dp)
        Box(grip.background(OrionColors.secondaryLabel, CircleShape))
    }
}

@Composable
private fun BoxScope.WindowFrame(
    w: ShellWindow,
    shown: Boolean,
    interactive: Boolean,
    covering: Boolean,
    active: Boolean,
    area: DesktopArea,
    stacked: Boolean,
    splitShare: Float,
    keyboardBounds: DesktopBounds?,
    title: String,
    job: ShellJob?,
    returnChip: String?,
    onReturn: () -> Unit,
    isSplit: Boolean,
    openCandidates: List<ShellWindow>,
    onSettled: (Boolean) -> Unit,
    onFocus: () -> Unit,
    onExpandPane: () -> Unit,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onMode: (String) -> Unit,
    onSwapSplit: () -> Unit,
    onOpenBesidePartner: (ShellWindow) -> Unit,
    onOpenBesideNewApp: (WindowType) -> Unit,
    onBounds: (Map<String, String>) -> Unit,
    onNewWindow: () -> Unit,
    onWindows: () -> Unit,
    openWindowCount: Int,
    content: @Composable () -> Unit,
) {
    val mode = w.desktopMode(area.compact)
    val density = LocalDensity.current.density
    var draft by remember(w.id) { mutableStateOf<DesktopBounds?>(null) }
    var resizingNow by remember(w.id) { mutableStateOf(false) }
    fun boundsFor(layout: String) = when (layout) {
        "max" -> DesktopBounds(0f, 0f, area.width, area.height)
        "left", "right" -> keyboardBounds ?: area.tile(stacked, layout == "left", splitShare)
        else -> draft?.let(area::fit) ?: area.floating(w.ui)
    }
    val bounds = boundsFor(mode)
    val layout = updateTransition(mode, label = "Window layout")
    val animatedBounds by layout.animateValue(DesktopBoundsVector, transitionSpec = {
        if (initialState == targetState) snap() else OrionMotion.move()
    }, label = "Window bounds") { boundsFor(it) }
    val visibility = remember(w.id) { MutableTransitionState(false) }
    val settled by rememberUpdatedState(onSettled)
    LaunchedEffect(shown, mode, covering) {
        visibility.targetState = shown
        snapshotFlow {
            visibility.isIdle && visibility.currentState == shown &&
                (!shown || layout.currentState == layout.targetState)
        }.first { it }
        settled(shown)
    }
    val currentBounds by rememberUpdatedState(bounds)
    val currentArea by rememberUpdatedState(area)
    val currentDensity by rememberUpdatedState(density)
    val commit by rememberUpdatedState(onBounds)
    val focus by rememberUpdatedState(onFocus)
    val changeMode by rememberUpdatedState(onMode)
    fun finishGesture(resizing: Boolean) {
        draft?.let {
            val fitted = currentArea.fit(it)
            val saved = currentArea.save(fitted)
            val position = saved.filterKeys { key ->
                (key == "leftShare" && fitted.width < currentArea.width) ||
                    (key == "topShare" && fitted.height < currentArea.height)
            }
            if (resizing) commit(saved) else if (position.isNotEmpty()) commit(position)
        }
        draft = null
    }
    val placement = Modifier.absoluteOffset { IntOffset((bounds.x * density).roundToInt(), (bounds.y * density).roundToInt()) }
        .size(bounds.width.dp, bounds.height.dp)
        .graphicsLayer {
            if (layout.isRunning && draft == null && bounds.width > 0 && bounds.height > 0) {
                val visual = animatedBounds
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = (visual.x - bounds.x) * density
                translationY = (visual.y - bounds.y) * density
                scaleX = visual.width / bounds.width
                scaleY = visual.height / bounds.height
            } else {
                translationX = 0f
                translationY = 0f
                scaleX = 1f
                scaleY = 1f
            }
        }
    val input = if (interactive) Modifier.pointerInput(w.id) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); focus() }
    } else Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
    val floating = mode == "float"
    val minimalTitle = bounds.width < 160f
    val corner by animateDpAsState(if (mode == "float") 14.dp else 0.dp, OrionMotion.move(), label = "Window corners")
    val shape = RoundedCornerShape(corner)
    AnimatedVisibility(
        visibility,
        modifier = placement,
        enter = fadeIn(OrionMotion.enter(180)) + scaleIn(OrionMotion.enter(), initialScale = .975f) +
            slideInVertically(OrionMotion.enter()) { (it / 24).coerceAtMost(20) },
        exit = fadeOut(OrionMotion.exit()) + scaleOut(OrionMotion.exit(), targetScale = .96f) +
            slideOutVertically(OrionMotion.exit()) { (it / 18).coerceAtMost(26) },
    ) {
        if (keyboardBounds != null && !active) {
            Row(
                Modifier.fillMaxSize().background(OrionColors.surface2)
                    .clickable(role = Role.Button, onClickLabel = "Switch split pane", onClick = onExpandPane)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(OrionIcons.Split, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                Text(title, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            return@AnimatedVisibility
        }
        Box(Modifier.fillMaxSize()) {
            val headerHeight = if (bounds.height < 140f) (bounds.height * .32f).dp else 44.dp
            Column(
                Modifier.fillMaxSize().padding(if (mode == "float") 3.dp else 0.dp)
                    .shadow(if (mode == "float") { if (active) 22.dp else 8.dp } else 0.dp, shape)
                    .clip(shape).background(OrionColors.bg)
                    .then(if (mode == "float") Modifier.border(
                        width = if (resizingNow) 1.5.dp else .5.dp,
                        color = if (resizingNow) OrionColors.accentText.copy(alpha = .75f) else Color.White.copy(alpha = if (active) .22f else .10f),
                        shape = shape,
                    ) else Modifier)
                    .then(input),
            ) {
                var menu by remember(interactive) { mutableStateOf(false) }
                var besideMenu by remember(interactive) { mutableStateOf(false) }
                val titleFill by animateColorAsState(if (active) Color(0xFF28282B) else Color(0xFF1C1C1E), OrionMotion.move(155), label = "Window focus")
                Row(
                Modifier.fillMaxWidth().height(headerHeight).background(titleFill)
                    .pointerInput(w.id, mode) {
                        detectTapGestures(onDoubleTap = { changeMode(if (mode == "max") "float" else "max") })
                    }
                    .then(if (floating) Modifier.pointerInput(w.id) {
                        detectDragGestures(onDragStart = { draft = currentBounds }, onDragEnd = { finishGesture(resizing = false) },
                            onDragCancel = { draft = null }) { change, drag ->
                            change.consume()
                            val current = currentArea.fit(draft ?: currentBounds)
                            draft = currentArea.fit(current.copy(x = current.x + drag.x / currentDensity, y = current.y + drag.y / currentDensity))
                        }
                    } else Modifier)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!minimalTitle) {
                    TrafficLight(Color(0xFFFF5F57), active, "Close $title", onClose)
                }
                if (bounds.width >= 250f) {
                    TrafficLight(Color(0xFFFEBC2E), active, "Minimize $title", onMinimize)
                    TrafficLight(Color(0xFF28C840), active, if (mode == "max") "Exit full screen" else "Full screen") {
                        onMode(if (mode == "max") "float" else "max")
                    }
                }
                if (returnChip != null && active && bounds.width >= 260f) {
                    Box(
                        Modifier.heightIn(min = 32.dp).clip(OrionShapes.pill).background(OrionColors.accentTint)
                            .clickable(role = Role.Button, onClick = onReturn).padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(OrionIcons.ReturnKey, null, Modifier.size(12.dp), tint = OrionColors.accentText)
                            Text(returnChip, Modifier.widthIn(max = 88.dp),
                                style = OrionType.rowTitle.copy(fontSize = 11.5.sp), color = OrionColors.accentText,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text(
                    if (resizingNow) "${bounds.width.roundToInt()} × ${bounds.height.roundToInt()}" else title,
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    style = OrionType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (resizingNow) OrionColors.accentText else if (active) OrionColors.label else OrionColors.secondaryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (job != null && bounds.width >= 260f && (job.active || job.state == OrionJobState.Failed)) {
                    val (pillBg, pillInk, pillTxt) = when (job.state) {
                        OrionJobState.NeedsYou -> Triple(OrionColors.needsYou.copy(alpha = .2f), OrionColors.needsYouText, "Needs OK")
                        OrionJobState.Failed -> Triple(OrionColors.failed.copy(alpha = .2f), OrionColors.failedText, "Failed")
                        OrionJobState.Running -> Triple(OrionColors.accentTint, OrionColors.accentText, "Working")
                        else -> Triple(OrionColors.surface3, OrionColors.secondaryLabel, job.state.label)
                    }
                    Box(Modifier.clip(OrionShapes.pill).background(pillBg).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Text(pillTxt, style = OrionType.rowTitle.copy(fontSize = 11.sp), color = pillInk, maxLines = 1, softWrap = false)
                    }
                }
                // Explicit labelled-accessible Open beside action right in window bar.
                Box {
                    Box(
                        Modifier.size(width = 40.dp, height = 44.dp).clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) { besideMenu = true }
                            .semantics { contentDescription = "Open beside" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(OrionIcons.Split, null, Modifier.size(17.dp),
                            tint = if (isSplit) OrionColors.accentText else OrionColors.secondaryLabel)
                    }
                    if (besideMenu) OrionContextMenu(buildList {
                        openCandidates.take(4).forEachIndexed { idx, candidate ->
                            add(OrionMenuAction("Pair · ${candidate.displayTitle}", {
                                besideMenu = false
                                onOpenBesidePartner(candidate)
                            }, OrionIcons.Split, dividerAfter = idx == openCandidates.take(4).lastIndex))
                        }
                        add(OrionMenuAction("Open Files beside", { besideMenu = false; onOpenBesideNewApp(WindowType.Files) }, OrionIcons.Files))
                        add(OrionMenuAction("Open Editor beside", { besideMenu = false; onOpenBesideNewApp(WindowType.Editor) }, OrionIcons.Editor))
                        add(OrionMenuAction("Open Browser / Preview beside", { besideMenu = false; onOpenBesideNewApp(WindowType.Preview) }, OrionIcons.BrowserWindow))
                        add(OrionMenuAction("Open Build & Run beside", { besideMenu = false; onOpenBesideNewApp(WindowType.Build) }, OrionIcons.Build))
                        add(OrionMenuAction("Open Terminal beside", { besideMenu = false; onOpenBesideNewApp(WindowType.Terminal) }, OrionIcons.Terminal))
                    }, { besideMenu = false }, compact = true)
                }
                Box {
                    Box(
                        Modifier.size(width = 40.dp, height = 44.dp).clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) { menu = true }
                            .semantics { contentDescription = "Window layout" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(OrionIcons.More, null, Modifier.size(17.dp), tint = OrionColors.secondaryLabel)
                    }
                    if (menu) OrionContextMenu(buildList {
                        add(OrionMenuAction("Windows ($openWindowCount)", { menu = false; onWindows() }, OrionIcons.Overview, shortcut = "Alt+Tab", dividerAfter = true))
                        add(OrionMenuAction("Full screen", { menu = false; onMode("max") }, OrionIcons.OpenWindow, shortcut = "Meta+↑"))
                        add(OrionMenuAction("Floating window", { menu = false; onMode("float") }, OrionIcons.BrowserWindow, shortcut = "Meta+↓"))
                        add(OrionMenuAction(if (stacked) "Top half" else "Left half", { menu = false; onMode("left") }, OrionIcons.Split, shortcut = "Meta+←"))
                        add(OrionMenuAction(if (stacked) "Bottom half" else "Right half", { menu = false; onMode("right") }, OrionIcons.Split, shortcut = "Meta+→", dividerAfter = true))
                        if (isSplit) {
                            add(OrionMenuAction("Swap split panes", { menu = false; onSwapSplit() }, OrionIcons.Swap))
                            add(OrionMenuAction("Unsplit (full screen)", { menu = false; onMode("max") }, OrionIcons.OpenWindow, dividerAfter = true))
                        }
                        add(OrionMenuAction("New window", { menu = false; onNewWindow() }, OrionIcons.Add, shortcut = "Meta+N"))
                        add(OrionMenuAction("Minimize", { menu = false; onMinimize() }, shortcut = "Meta+M"))
                        add(OrionMenuAction("Close window", { menu = false; onClose() }, OrionIcons.CloseWindow, shortcut = "Meta+W", destructive = true))
                    }, { menu = false }, compact = true)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                content()
            }
        }
        if (floating) {
            FloatingResizeHandles(
                windowId = w.id,
                headerHeight = headerHeight,
                resizingNow = resizingNow,
                onDragDelta = { dxPx, dyPx, left, right, bottom ->
                    val start = draft ?: currentBounds
                    draft = currentArea.resize(
                        bounds = start,
                        dx = dxPx / currentDensity,
                        dy = dyPx / currentDensity,
                        resizeLeft = left,
                        resizeRight = right,
                        resizeBottom = bottom,
                    )
                },
                onDragStart = {
                    resizingNow = true
                    draft = currentBounds
                },
                onDragEnd = {
                    resizingNow = false
                    finishGesture(resizing = true)
                },
                onDragCancel = {
                    resizingNow = false
                    draft = null
                },
            )
        }
        }
    }
}

@Composable
private fun BoxScope.FloatingResizeHandles(
    windowId: String,
    headerHeight: Dp,
    resizingNow: Boolean,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDragDelta: (dxPx: Float, dyPx: Float, left: Boolean, right: Boolean, bottom: Boolean) -> Unit,
) {
    val currentStart by rememberUpdatedState(onDragStart)
    val currentEnd by rememberUpdatedState(onDragEnd)
    val currentCancel by rememberUpdatedState(onDragCancel)
    val currentDelta by rememberUpdatedState(onDragDelta)
    val edgeKey: (String) -> Any = { edge -> "$windowId:$edge" }
    fun Modifier.resizeTouch(edge: String, left: Boolean = false, right: Boolean = false, bottom: Boolean = false) =
        pointerInput(edgeKey(edge)) {
            detectDragGestures(
                onDragStart = { currentStart() },
                onDragEnd = { currentEnd() },
                onDragCancel = { currentCancel() },
            ) { change, drag ->
                change.consume()
                currentDelta(drag.x, drag.y, left, right, bottom)
            }
        }

    val arcTint = if (resizingNow) OrionColors.accentText else Color.White.copy(alpha = .55f)
    // Left and right edge resize strips along the window body
    Box(Modifier.align(Alignment.BottomStart).padding(top = headerHeight, bottom = 40.dp).fillMaxHeight().width(14.dp)
        .resizeTouch("left", left = true).semantics { contentDescription = "Resize left edge" })
    Box(Modifier.align(Alignment.BottomEnd).padding(top = headerHeight, bottom = 40.dp).fillMaxHeight().width(14.dp)
        .resizeTouch("right", right = true).semantics { contentDescription = "Resize right edge" })
    // Bottom edge resize strip + subtle Android freeform pill indicator
    Box(
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 42.dp).fillMaxWidth().height(16.dp)
            .resizeTouch("bottom", bottom = true).semantics { contentDescription = "Resize bottom edge" },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.padding(bottom = 5.dp).size(width = 30.dp, height = 3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (resizingNow) OrionColors.accentText else Color.White.copy(alpha = .28f)),
        )
    }
    // Android-style curved corner grips (Bottom-Left & Bottom-Right)
    FloatingCornerGrip(
        alignment = Alignment.BottomStart,
        startAngle = 90f,
        tint = arcTint,
        description = "Resize window from bottom left corner",
        modifier = Modifier.resizeTouch("bottomLeft", left = true, bottom = true),
    )
    FloatingCornerGrip(
        alignment = Alignment.BottomEnd,
        startAngle = 0f,
        tint = arcTint,
        description = "Resize window",
        modifier = Modifier.resizeTouch("bottomRight", right = true, bottom = true),
    )
}

@Composable
private fun BoxScope.FloatingCornerGrip(
    alignment: Alignment,
    startAngle: Float,
    tint: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    Box(
        Modifier.align(alignment).size(42.dp).then(modifier).semantics { contentDescription = description },
        contentAlignment = alignment,
    ) {
        Canvas(Modifier.padding(4.dp).size(18.dp)) {
            drawArc(
                color = tint,
                startAngle = startAngle,
                sweepAngle = 90f,
                useCenter = false,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun TrafficLight(color: Color, active: Boolean, label: String, onClick: () -> Unit) {
    val fill by animateColorAsState(if (active) color else Color(0xFF4A4A4E), OrionMotion.move(155), label = "Window control")
    Box(Modifier.size(width = 34.dp, height = 44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(13.5.dp).background(fill, CircleShape)
            .border(.5.dp, Color.Black.copy(alpha = .28f), CircleShape))
    }
}

// ---------------------------------------------------------------------------------------------
// Edge Taskbar & Pinned Desk Dock

private enum class Edge { Left, Right, Top, Bottom }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxScope.EdgeBar(
    backdrop: GlassBackdrop,
    shell: ShellState,
    active: ShellWindow?,
    open: Boolean,
    setOpen: (Boolean) -> Unit,
    compact: Boolean,
    attention: Int,
    onSearch: () -> Unit,
    onAssistant: () -> Unit,
    onDesktop: () -> Unit,
    onSwitcher: (String) -> Unit,
    onWindow: (List<ShellWindow>) -> Unit,
    groups: (ShellWindow) -> List<ShellWindow>,
    onApp: (String) -> Unit,
    onClose: (List<ShellWindow>) -> Unit,
    onControl: () -> Unit,
    onActivity: () -> Unit,
    onReturn: () -> Unit,
) {
    val context = LocalContext.current
    val desktopPrefs = remember { context.getSharedPreferences("desktop", Context.MODE_PRIVATE) }
    var edge by remember { mutableStateOf(Edge.entries.getOrElse(desktopPrefs.getInt("edge", 1)) { Edge.Right }) }
    var along by remember { mutableFloatStateOf(desktopPrefs.getFloat("along", .38f).takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: .38f) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density
    val vertical = edge == Edge.Left || edge == Edge.Right
    val windows = shell.windows.filter { it.open }
    val running = windows.map { it.appId() }.toSet()

    BoxWithConstraints(Modifier.matchParentSize()) {
        val w = maxWidth.value; val h = maxHeight.value
        AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(OrionMotion.enter(185)), exit = fadeOut(OrionMotion.exit())) {
            val dismiss = if (open) Modifier
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { setOpen(false) }
                .semantics { contentDescription = "Close taskbar" } else Modifier
            Spacer(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .28f)).then(dismiss))
        }
        val edgeInset = 2f
        val handleW = minOf(w, if (vertical) 20f else 68f)
        val handleH = minOf(h, if (vertical) 68f else 20f)
        val hx = when (edge) {
            Edge.Left -> edgeInset
            Edge.Right -> (w - handleW - edgeInset).coerceAtLeast(0f)
            else -> ((w - handleW) * along).coerceIn(0f, (w - handleW).coerceAtLeast(0f))
        }
        val hy = when (edge) {
            Edge.Top -> edgeInset
            Edge.Bottom -> (h - handleH - edgeInset).coerceAtLeast(0f)
            else -> ((h - handleH) * along).coerceIn(0f, (h - handleH).coerceAtLeast(0f))
        }
        AnimatedVisibility(
            !open,
            Modifier.absoluteOffset {
                IntOffset(((hx + dragX).coerceIn(0f, (w - handleW).coerceAtLeast(0f)) * density).roundToInt(),
                    ((hy + dragY).coerceIn(0f, (h - handleH).coerceAtLeast(0f)) * density).roundToInt())
            }.size(handleW.dp, handleH.dp),
            enter = fadeIn(OrionMotion.enter(170)),
            exit = fadeOut(OrionMotion.exit(100)),
        ) {
            var started by remember { mutableLongStateOf(0L) }
            // Keep Left/Right Edge Card swipes isolated from Android edge Back gesture (capped well under 200dp).
            val exclusionMod = if (vertical && Build.VERSION.SDK_INT >= 29) Modifier.systemGestureExclusion() else Modifier
            Box(
                Modifier.fillMaxSize().then(exclusionMod)
                    .pointerInput(edge, w, h) { detectTapGestures { setOpen(true) } }
                    .pointerInput(edge, w, h) {
                        detectDragGestures(
                            onDragStart = { started = System.currentTimeMillis(); dragX = 0f; dragY = 0f },
                            onDragEnd = {
                                val inward = when (edge) {
                                    Edge.Left -> dragX; Edge.Right -> -dragX; Edge.Top -> dragY; Edge.Bottom -> -dragY
                                }
                                val sideways = if (vertical) abs(dragY) else abs(dragX)
                                if (inward > 22f && inward > sideways && System.currentTimeMillis() - started < 480) {
                                    setOpen(true)
                                } else {
                                    val cx = (hx + dragX + handleW / 2).coerceIn(0f, w)
                                    val cy = (hy + dragY + handleH / 2).coerceIn(0f, h)
                                    val next = listOf(Edge.Left to cx, Edge.Right to w - cx, Edge.Top to cy, Edge.Bottom to h - cy)
                                        .minBy { it.second }.first
                                    edge = next
                                    val span = if (next == Edge.Left || next == Edge.Right) h else w
                                    val center = if (next == Edge.Left || next == Edge.Right) cy else cx
                                    val length = minOf(span, 72f)
                                    along = if (span > length) ((center - length / 2) / (span - length)).coerceIn(0f, 1f) else .38f
                                    desktopPrefs.edit().putInt("edge", next.ordinal).putFloat("along", along).apply()
                                }
                                dragX = 0f; dragY = 0f
                            },
                            onDragCancel = { dragX = 0f; dragY = 0f },
                        ) { change, drag ->
                            change.consume()
                            dragX += drag.x / density
                            dragY += drag.y / density
                        }
                    }
                    .semantics { contentDescription = "Taskbar. Tap or swipe in to open, drag to move" + if (attention > 0) ". $attention need you" else "" },
                contentAlignment = when (edge) {
                    Edge.Right -> Alignment.CenterEnd
                    Edge.Left -> Alignment.CenterStart
                    Edge.Top -> Alignment.TopCenter
                    Edge.Bottom -> Alignment.BottomCenter
                },
            ) {
                Box(Modifier.padding(2.dp).size(if (vertical) 5.dp else 48.dp, if (vertical) 50.dp else 5.dp)
                    .shadow(4.dp, CircleShape)
                    .background(Color.White.copy(alpha = .76f), CircleShape)
                    .border(.5.dp, Color.Black.copy(alpha = .32f), CircleShape))
                if (attention > 0) Box(
                    Modifier.align(when (edge) {
                        Edge.Right -> Alignment.TopEnd
                        Edge.Left -> Alignment.TopStart
                        else -> Alignment.CenterStart
                    })
                        .size(15.dp).background(OrionColors.needsYou, CircleShape).border(1.5.dp, Color.Black, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$attention", style = OrionType.rowTitle.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                }
            }
        }

        val alignment = when (edge) {
            Edge.Left -> Alignment.CenterStart; Edge.Right -> Alignment.CenterEnd
            Edge.Top -> Alignment.TopCenter; Edge.Bottom -> Alignment.BottomCenter
        }
        val direction = if (edge == Edge.Left || edge == Edge.Top) -1 else 1
        val enterSlide = if (vertical) slideInHorizontally(OrionMotion.enter()) { direction * it / 3 }
        else slideInVertically(OrionMotion.enter()) { direction * it / 3 }
        val exitSlide = if (vertical) slideOutHorizontally(OrionMotion.exit()) { direction * it / 3 }
        else slideOutVertically(OrionMotion.exit()) { direction * it / 3 }

        AnimatedVisibility(open, Modifier.align(alignment),
            enter = fadeIn(OrionMotion.enter(180)) + enterSlide,
            exit = fadeOut(OrionMotion.exit()) + exitSlide) {
            val shortScreen = maxHeight < 480.dp
            val iconSize = if (shortScreen) 36.dp else if (compact) 42.dp else 48.dp
            val topSection: @Composable () -> Unit = {
                BarLabeledPill(
                    label = if (windows.isEmpty()) "Windows" else "Windows (${windows.size})",
                    description = "All ${windows.size} windows",
                    tinted = true,
                ) { onSwitcher("All") }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarButton(OrionIcons.Shelf, "Show desktop", onDesktop)
                    BarButton(OrionIcons.Search, "Search", onSearch)
                }
                if (attention > 0) {
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(OrionColors.needsYou.copy(alpha = .18f))
                        .border(1.dp, OrionColors.needsYou.copy(alpha = .65f), RoundedCornerShape(12.dp))
                        .clickable { onActivity() }.padding(horizontal = 8.dp, vertical = 5.dp)) {
                        Text("$attention alert${if (attention == 1) "" else "s"}", style = OrionType.rowTitle.copy(fontSize = 11.sp), color = OrionColors.needsYouText)
                    }
                }
                shell.returnPoint?.let { pt ->
                    shell.windows.firstOrNull { it.id == pt.windowId }?.let { rw ->
                        BarLabeledPill("↩ ${rw.displayTitle.take(10)}", "Return to ${rw.displayTitle}", tinted = true, onClick = onReturn)
                    }
                }
            }
            val middleSection: @Composable () -> Unit = {
                // Show split pairs + up to 6 recent windows directly; overflow stacks into Windows Switcher filters.
                val combos = windows.map(groups).filter { it.size > 1 }.distinctBy { it.map { w -> w.id }.sorted() }
                combos.forEach { members ->
                    key(members.joinToString { it.id }) {
                        var menu by remember { mutableStateOf(false) }
                        val focused = members.any { it.id == active?.id }
                        Box {
                            BarGroup(members, iconSize, focused, onClick = { onWindow(members) }, onHold = { menu = true })
                            if (menu) OrionContextMenu(listOf(
                                OrionMenuAction("Show split", { menu = false; onWindow(members) }, OrionIcons.OpenWindow),
                                OrionMenuAction("Close split pair", { menu = false; onClose(members) }, OrionIcons.CloseWindow, destructive = true),
                            ), { menu = false }, compact = true)
                        }
                    }
                }

                val singletons = windows.filter { groups(it).size == 1 }
                if (singletons.size <= 6) {
                    singletons.forEach { win ->
                        key(win.id) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                BarApp(appFor(win), windowShort(win), iconSize, running = true, focused = win.id == active?.id,
                                    onClick = { onWindow(listOf(win)) }, onHold = { menu = true })
                                if (menu) OrionContextMenu(listOf(
                                    OrionMenuAction(windowShort(win), { menu = false; onWindow(listOf(win)) }, OrionIcons.OpenWindow),
                                    OrionMenuAction("New window", { menu = false; onApp(win.appId()) }, OrionIcons.Add),
                                    OrionMenuAction("Close window", { menu = false; onClose(listOf(win)) }, OrionIcons.CloseWindow, destructive = true),
                                ), { menu = false }, compact = true)
                            }
                        }
                    }
                } else {
                    singletons.take(4).forEach { win ->
                        key(win.id) {
                            BarApp(appFor(win), windowShort(win), iconSize, running = true, focused = win.id == active?.id,
                                onClick = { onWindow(listOf(win)) }, onHold = { onSwitcher("All") })
                        }
                    }
                    val restByApp = singletons.drop(4).groupBy { it.appId() }
                    restByApp.forEach { (appId, list) ->
                        val baseApp = osApps.firstOrNull { it.id == appId } ?: appFor(list.first())
                        val stackFilter = when {
                            list.first().type == WindowType.Agent -> list.first().ui["provider"] ?: baseApp.label
                            list.first().type == WindowType.Browser || list.first().type == WindowType.Preview -> "Browser"
                            else -> list.first().type.label
                        }
                        BarApp(baseApp, "${baseApp.label} (${list.size})", iconSize, running = true, focused = false,
                            onClick = { onSwitcher(stackFilter) }, onHold = { onSwitcher(stackFilter) })
                    }
                }

                if (windows.isNotEmpty()) BarDivider(vertical)
                pinned.filter { it !in running }.mapNotNull { id -> osApps.firstOrNull { it.id == id } }.forEach { app ->
                    BarApp(app, app.label, iconSize, running = false, focused = false, onClick = { onApp(app.id) }, onHold = { onApp(app.id) })
                }
            }
            val bottomSection: @Composable () -> Unit = {
                // Clean 3-action system cluster without inline quick-toggle clutter (toggles live in Control Center).
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarButton(OrionIcons.AgentTools, "Ask Orion", onAssistant)
                    Box {
                        BarButton(OrionIcons.Notifications, if (attention > 0) "Activity, $attention need you" else "Activity", onActivity)
                        if (attention > 0) Box(
                            Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp).background(OrionColors.needsYou, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$attention", style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                        }
                    }
                }
                StatusButton(onControl)
            }

            val panelShape = RoundedCornerShape(22.dp)
            if (vertical) {
                GlassSurface(
                    Modifier.systemBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(0.dp))
                        .shadow(24.dp, panelShape)
                        .border(.5.dp, Color.White.copy(alpha = .16f), panelShape),
                    backdrop = backdrop,
                    shape = panelShape,
                ) {
                    Column(
                        Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        topSection()
                        BarDivider(true)
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) { middleSection() }
                        BarDivider(true)
                        bottomSection()
                    }
                }
            } else {
                GlassSurface(
                    Modifier.systemBarsPadding()
                        .padding(horizontal = minOf(12.dp, maxWidth / 10), vertical = 8.dp)
                        .widthIn(max = (maxWidth - 24.dp).coerceAtLeast(0.dp))
                        .shadow(24.dp, panelShape)
                        .border(.5.dp, Color.White.copy(alpha = .16f), panelShape),
                    backdrop = backdrop,
                    shape = panelShape,
                ) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        topSection()
                        BarDivider(false)
                        middleSection()
                        BarDivider(false)
                        bottomSection()
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.DeskPinnedDock(
    backdrop: GlassBackdrop,
    shell: ShellState,
    active: ShellWindow?,
    attention: Int,
    prefs: DesktopPrefs,
    groups: (ShellWindow) -> List<ShellWindow>,
    onSearch: () -> Unit,
    onAssistant: () -> Unit,
    onDesktop: () -> Unit,
    onSwitcher: (String) -> Unit,
    onWindow: (List<ShellWindow>) -> Unit,
    onApp: (String) -> Unit,
    onClose: (List<ShellWindow>) -> Unit,
    onControl: () -> Unit,
    onActivity: () -> Unit,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val windows = shell.windows.filter { it.open }
    val running = windows.map { it.appId() }.toSet()
    val dockShape = RoundedCornerShape(22.dp)
    val narrow = LocalConfiguration.current.screenWidthDp < 460
    val dockIcon = if (narrow) 40.dp else 46.dp
    GlassSurface(
        Modifier.align(Alignment.BottomCenter).then(modifier).padding(horizontal = if (narrow) 8.dp else 14.dp, vertical = 8.dp)
            .shadow(22.dp, dockShape).border(.5.dp, Color.White.copy(alpha = .16f), dockShape),
        backdrop = backdrop,
        shape = dockShape,
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (narrow) 8.dp else 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 5.dp else 8.dp),
        ) {
            BarLabeledPill("Windows (${windows.size})", "Window Switcher", tinted = true) { onSwitcher("All") }
            BarButton(OrionIcons.Shelf, "Desktop", onDesktop)
            BarButton(OrionIcons.Search, "Search", onSearch)
            BarButton(OrionIcons.AgentTools, "Ask Orion", onAssistant)
            shell.returnPoint?.let { pt ->
                shell.windows.firstOrNull { it.id == pt.windowId }?.let { rw ->
                    BarLabeledPill("↩ ${rw.displayTitle.take(12)}", "Return", tinted = true, onClick = onReturn)
                }
            }
            BarDivider(false)
            windows.map(groups).distinctBy { it.map { w -> w.id }.sorted() }.take(8).forEach { members ->
                key(members.joinToString { it.id }) {
                    val focused = members.any { it.id == active?.id }
                    if (members.size == 1) {
                        BarApp(appFor(members[0]), windowShort(members[0]), dockIcon, running = true, focused = focused,
                            onClick = { onWindow(members) }, onHold = { onClose(members) })
                    } else {
                        BarGroup(members, dockIcon, focused, onClick = { onWindow(members) }, onHold = { onClose(members) })
                    }
                }
            }
            pinned.filter { it !in running }.mapNotNull { id -> osApps.firstOrNull { it.id == id } }.forEach { app ->
                BarApp(app, app.label, dockIcon, running = false, focused = false, onClick = { onApp(app.id) }, onHold = { onApp(app.id) })
            }
            BarDivider(false)
            StatusButton(onControl)
            Box {
                BarButton(OrionIcons.Notifications, "Activity", onActivity)
                if (attention > 0) Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp).background(OrionColors.needsYou, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$attention", style = OrionType.rowTitle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                }
            }
            BarButton(OrionIcons.Shelf, "Auto-hide Dock") { prefs.updateDockPinned(false) }
        }
    }
}

@Composable
private fun BarLabeledPill(label: String, description: String, tinted: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 36.dp).clip(OrionShapes.pill)
        .background(if (tinted) OrionColors.accentTint else OrionColors.surface3)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }.padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Text(label, style = OrionType.rowTitle.copy(fontSize = 11.5.sp),
            color = if (tinted) OrionColors.accentText else Color.White, maxLines = 1, softWrap = false)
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
        Box(Modifier.size(size).clip(RoundedCornerShape(size * .225f)).background(Color.White.copy(alpha = .14f)).padding(3.dp)) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                members.take(2).forEach { AppGlyph(appFor(it), (size - 8.dp) / 2) }
            }
        }
        Text(members.take(2).joinToString(" + ") { windowShort(it) }, Modifier.padding(horizontal = 4.dp),
            style = OrionType.body.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
            color = Color.White.copy(alpha = .9f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Box(Modifier.size(4.dp).background(Color.White.copy(alpha = .85f), CircleShape))
    }
}

private fun windowShort(w: ShellWindow): String = w.title.takeIf { w.ui.containsKey(LINUX_APP_ID) } ?: when (w.type) {
    WindowType.Agent -> w.title.substringAfter(" · ", appFor(w).label)
    WindowType.Terminal -> "Terminal"
    WindowType.Editor -> w.ui["document"]?.substringAfterLast('/')?.ifBlank { "Editor" } ?: "Editor"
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
        Text(label, Modifier.padding(horizontal = 4.dp), style = OrionType.body.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = .9f),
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
// Control Center & Toggles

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
    LaunchedEffect(toggles) { while (true) { kotlinx.coroutines.delay(10_000); toggles.refresh() } }
    return toggles
}

@Composable
private fun ControlCenter(
    shell: ShellState,
    store: ShellStore,
    prefs: DesktopPrefs,
    dismiss: () -> Unit,
    activity: () -> Unit,
    taskManager: () -> Unit,
    settings: () -> Unit,
) {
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
        Spacer(Modifier.height(10.dp))
        SectionHeader("Display & Mirroring")
        Spacer(Modifier.height(6.dp))
        SegmentedControl(
            DeskLayoutMode.entries.map { it.label },
            prefs.layoutMode.ordinal,
            { prefs.updateLayoutMode(DeskLayoutMode.entries[it]) },
            trackColor = OrionColors.surface2,
            segmentHeight = 32.dp,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).clickable(onClick = activity).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(OrionIcons.Activity, null, Modifier.size(22.dp), tint = if (needs > 0) OrionColors.needsYou else Color.White)
            Column(Modifier.weight(1f)) {
                Text("Activity", style = OrionType.rowTitle.copy(fontSize = 15.sp), color = Color.White)
                Text(listOfNotNull("$running running", if (needs > 0) "$needs need you" else null).joinToString(" · "),
                    style = OrionType.secondary.copy(fontSize = 13.sp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (t.battery >= 0) "Battery ${t.battery}%" + if (t.charging) " · Charging" else "" else "Battery",
                Modifier.weight(1f), style = OrionType.rowTitle.copy(fontSize = 15.sp), color = Color.White)
            PillButton("Performance", taskManager, style = PillStyle.Primary)
            Spacer(Modifier.width(8.dp))
            PillButton("Settings", settings)
        }
    }
}

@Composable
private fun CcToggle(icon: ImageVector, label: String, value: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Switch, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(40.dp).background(if (on) OrionColors.accentFill else OrionColors.surface3, CircleShape), contentAlignment = Alignment.Center) {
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
// Spotlight Search

@Composable
private fun Spotlight(
    dismiss: () -> Unit,
    allApps: List<OsApp>,
    openWindows: List<ShellWindow>,
    focusWindow: (ShellWindow) -> Unit,
    openApp: (String) -> Unit,
    folders: () -> List<String>,
    openFolder: (String) -> Unit,
    askOrion: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember { runCatching(folders).getOrDefault(emptyList()) }
    val needle = query.trim()
    val matchingWindows = openWindows.filter {
        needle.isNotEmpty() && (it.title.contains(needle, true) || it.displayTitle.contains(needle, true) ||
            it.ui["url"]?.contains(needle, true) == true)
    }.take(6)
    val apps = allApps.filter { needle.isEmpty() || it.label.contains(needle, ignoreCase = true) }
    val dirs = all.filter { needle.isEmpty() || it.contains(needle, ignoreCase = true) }.take(8)
    OrionSheet("Search", dismiss, showTitle = false) {
        OrionField(query, { query = it }, "Search apps, open windows & Drive folders", focus = true, fill = OrionColors.surface2)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2)
                .clickable(onClick = askOrion).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AssistantOrb(28)
                Column(Modifier.weight(1f)) {
                    Text(if (needle.isEmpty()) "Ask Orion Assistant…" else "Ask Orion: “$needle”",
                        style = OrionType.rowTitle.copy(fontSize = 14.5.sp), color = OrionColors.accentText)
                    Text("Control windows, create projects, or run commands", style = OrionType.secondary.copy(fontSize = 12.sp))
                }
            }
            if (matchingWindows.isNotEmpty()) {
                SectionHeader("Open windows")
                matchingWindows.forEach { w ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { focusWindow(w) }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppGlyph(appFor(w), 32.dp)
                        Text(w.displayTitle, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 15.sp), color = Color.White, maxLines = 1)
                        Text("Switch", style = OrionType.secondary.copy(color = OrionColors.accentText, fontSize = 13.sp))
                    }
                }
            }
            if (apps.isNotEmpty()) SectionHeader("Apps")
            apps.forEach { app ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openApp(app.id) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppGlyph(app, 34.dp)
                    Text(app.label, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 15.sp), color = Color.White)
                    Text("Open", style = OrionType.secondary.copy(fontSize = 13.sp, color = OrionColors.accentText))
                }
            }
            if (dirs.isNotEmpty()) SectionHeader("Folders on Orion")
            dirs.forEach { rel ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openFolder(rel) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(OrionIcons.Folder, null, Modifier.size(30.dp), tint = OrionColors.accentText)
                    Column(Modifier.weight(1f)) {
                        Text(rel.substringAfterLast('/'), style = OrionType.body.copy(fontSize = 15.sp), color = Color.White)
                        Text("~/$rel", style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1)
                    }
                }
            }
            if (apps.isEmpty() && dirs.isEmpty() && matchingWindows.isEmpty()) {
                Text("No apps, windows, or folders match “$needle”.", Modifier.padding(8.dp), style = OrionType.secondary)
            }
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
