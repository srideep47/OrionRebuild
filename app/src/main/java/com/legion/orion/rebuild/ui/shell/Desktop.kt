package com.legion.orion.rebuild.ui.shell

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.animateFloatAsState
import com.legion.orion.rebuild.ui.*
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.legion.orion.rebuild.ui.DEMO_DIGEST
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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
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
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.runtime.AndroidBlender
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.runtime.LinuxDesktopApp
import com.legion.orion.rebuild.shell.SESSION_ARCHIVED
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.LocalWindowRenderVisible
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val glyphScale: Float = .64f,
)

private val Blue = Color(0xFF36A3FF)
private val DeepBlue = Color(0xFF0A6CFF)
internal const val ANDROID_BLENDER_APP = "android-blender"

internal fun systemApp(id: String): OsApp = osApps.first { it.id == id }

internal val osApps = listOf(
    OsApp("files", "Files", Color(0xFFEAF5FF), Color(0xFFBBDDF8), drawable = R.drawable.os_home_files, ink = Color.Unspecified, glyphScale = .86f),
    OsApp("terminal", "Terminal", Color(0xFF323236), Color(0xFF141416), icon = OrionIcons.Terminal, ink = Color(0xFF71E0AE)),
    OsApp("editor", "Editor", Color(0xFF7876F5), Color(0xFF524FE0), drawable = R.drawable.os_home_code),
    OsApp("Claude", "Claude Code", Color(0xFFE28363), Color(0xFFD97757), drawable = R.drawable.os_home_claude, ink = Color.Unspecified),
    OsApp("Codex", "Codex", Color(0xFF262B35), Color(0xFF10121A), drawable = R.drawable.os_home_codex, ink = Color.Unspecified),
    OsApp("Antigravity", "Antigravity", Color.White, Color(0xFFEEF2F8), drawable = R.drawable.os_home_antigravity, ink = Color.Unspecified, glyphScale = .84f),
    OsApp("Grok", "Grok Build", Color(0xFF242428), Color(0xFF050507), drawable = R.drawable.os_home_grok, ink = Color.Unspecified, glyphScale = .86f),
    OsApp("Orion", "Orion Agent", Color(0xFF249AFF), Color(0xFF005CE6), drawable = R.drawable.os_home_orion, ink = Color.Unspecified),
    OsApp("browser", "Browser", Color(0xFF264D73), Color(0xFF142E4C), drawable = R.drawable.os_home_browser, ink = Color.Unspecified, glyphScale = .82f),
    OsApp("git", "Git", Color(0xFFFFF7F1), Color(0xFFF7DED3), drawable = R.drawable.os_home_git, ink = Color.Unspecified),
    OsApp("build", "Build & Run", Color(0xFF25A9FF), Color(0xFF0460D4), drawable = R.drawable.os_home_build, ink = Color.Unspecified),
    OsApp("linux", "Linux Apps", Color(0xFFE95420), Color(0xFFC43A15), drawable = R.drawable.os_home_linux, ink = Color.Unspecified),
    OsApp("store", "App Store", Color(0xFF1D8F7D), Color(0xFF105C58), drawable = R.drawable.os_home_store, ink = Color.Unspecified, glyphScale = .80f),
    OsApp("activity", "Activity", Color(0xFF45E06C), Color(0xFF22AE44), drawable = R.drawable.os_home_activity),
    OsApp("taskmanager", "Task Manager", Color(0xFF242A36), Color(0xFF10141C), drawable = R.drawable.os_home_taskmanager, ink = Color.Unspecified),
    OsApp("settings", "Settings", Color(0xFF5A6579), Color(0xFF313B50), drawable = R.drawable.os_home_settings, ink = Color.Unspecified, glyphScale = .80f),
    OsApp(ANDROID_BLENDER_APP, "Blender (Android)", Color(0xFFAD4D27), Color(0xFF723018), icon = OrionIcons.Cube),
)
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
    WindowType.AgentApp -> ui["provider"].orEmpty()
}

internal fun appFor(window: ShellWindow): OsApp = osApps.firstOrNull { it.id == window.appId() }
    ?: window.ui[LINUX_APP_ID]?.let { linuxAppIcon(it, window.title, window.type == WindowType.Preview) }
    ?: OsApp(window.appId(), window.type.label, Color(0xFF636366), Color(0xFF3A3A3C), icon = window.type.icon())

private fun linuxAppIcon(id: String, name: String, graphical: Boolean, iconFile: File? = null): OsApp =
    OsApp(id, name, Color(0xFF49586F), Color(0xFF252D41),
        icon = if (graphical) OrionIcons.BrowserWindow else OrionIcons.Terminal, iconFile = iconFile)

/** Launches from the desktop and Spotlight; Files and agents can hand a window an app to open in a folder. */
internal val LocalLaunch = compositionLocalOf<LaunchTool?> { null }
internal val LocalDesktopPrefs = staticCompositionLocalOf<DesktopPrefs?> { null }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun OrionDesktop(
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    store: ShellStore,
    launch: (WindowType, String?, String?, Boolean) -> Unit,
    folders: () -> List<String>,
    openFolder: (String) -> String?,
    linuxApps: List<LinuxDesktopApp>,
    openLinuxApp: (LinuxDesktopApp) -> Unit,
    onCreateProject: (String?) -> Unit = {},
    windowContent: @Composable (ShellWindow, (ShellWindow) -> Unit, () -> Unit) -> Unit,
) {
    val shell by store.state.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val context = LocalContext.current
    val manager = store.windows
    val rendered = shell
    val onRecover: (ShellJob) -> Unit = { job ->
        model.restartJob(com.legion.orion.rebuild.shell.RestartReview.capture(job, rendered, state.projects))
    }
    val desktopConfig = LocalConfiguration.current
    val frameScope = rememberCoroutineScope()
    val hostView = LocalView.current
    val hostDisplay = rememberDesktopDisplay(hostView)
    val assistantWindows = remember(store, desktopConfig.screenWidthDp, desktopConfig.screenHeightDp,
        desktopConfig.densityDpi, hostView, hostDisplay) {
        AssistantWindows(store, frameScope) { hostView.desktopDisplay() }
    }
    DisposableEffect(model, assistantWindows, lifecycleState) {
        if (lifecycleState == Lifecycle.State.RESUMED) model.windowControls = assistantWindows
        onDispose {
            assistantWindows.interrupt()
            if (model.windowControls === assistantWindows) model.windowControls = null
        }
    }
    val prefs = rememberDesktopPrefs()
    DisposableEffect(model, prefs) {
        model.desktopPrefs = prefs
        onDispose { if (model.desktopPrefs === prefs) model.desktopPrefs = null }
    }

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

        // Keep an unsent Ask Orion draft when navigation removes the sheet from composition.
        val host = context as? com.legion.orion.rebuild.MainActivity
        val drafts = host?.assistantEditors?.drafts ?: remember { AssistantDrafts(mutableStateOf("")) }
        val overlayState = rememberSaveable { mutableStateOf("") }
        var overlay by overlayState
        // Showing the switcher should not invalidate the wallpaper, launcher, menus and every icon.
        val otherOverlay by remember(overlayState) {
            derivedStateOf { overlayState.value.takeUnless { it == "switcher" }.orEmpty() }
        }
        var switcherFilter by rememberSaveable { mutableStateOf("All") }
        var switcherMenuWindow by remember { mutableStateOf<ShellWindow?>(null) }
        var pickerFor by rememberSaveable(stateSaver = AgentPickerOrigin.saver) { mutableStateOf<AgentPickerOrigin?>(null) }
        // Where the user is working. It outlives the last window so Home can return to it.
        var spaceId by rememberSaveable { mutableStateOf(DRIVE_ID) }
        var openInSpace by rememberSaveable { mutableStateOf<String?>(null) }
        var renaming by remember { mutableStateOf<ShellWindow?>(null) }
        val start = rememberSessionStart()
        val flight = remember { SendFlight() }
        var barOpen by rememberSaveable { mutableStateOf(false) }
        var appsFrom by remember { mutableStateOf<String?>(null) }
        var archivedFrom by remember { mutableStateOf<String?>(null) }

        DisposableEffect(host, lifecycleState) {
            val shortcut: () -> Boolean = {
                if (overlay.isNotEmpty() || pickerFor != null) false else {
                    barOpen = false
                    overlay = "assistant"
                    true
                }
            }
            val voiceDestination = { prefs.draftDestination(store.state.value) }
            val review: (LiveDraft, VoiceDecision.Choice?) -> VoiceDecision = { transcript, choice ->
                if (overlay.isNotEmpty() || pickerFor != null) VoiceDecision.Busy
                else drafts.reviewLive(transcript, voiceDestination(), choice, shortcut)
            }
            if (lifecycleState == Lifecycle.State.RESUMED) {
                host?.askOrionShortcut = {
                    if (!shortcut()) false else {
                        val editor = drafts.current
                        host.openingAssistantInput = { code ->
                            // MainActivity releases this handler on focus loss or pause.
                            overlay == "assistant" &&
                                drafts.typeDuringOpen(editor, code) { prefs.draftDestination(store.state.value) }
                        }
                        true
                    }
                }
                host?.liveDesktopAvailable = {
                    overlay.isEmpty() && pickerFor == null && switcherMenuWindow == null &&
                        openInSpace == null && renaming == null && appsFrom == null && !barOpen
                }
                host?.voiceDestination = voiceDestination
                host?.reviewVoiceDraft = review
            }
            onDispose {
                host?.liveDesktopAvailable = null
                host?.openingAssistantInput = null
                host?.askOrionShortcut = null
                if (host?.voiceDestination === voiceDestination) host.voiceDestination = null
                if (host?.reviewVoiceDraft === review) host.reviewVoiceDraft = null
            }
        }

        val holder = rememberSaveableStateHolder()
        val warmWindows = remember { warmWindowBudget(context) }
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

        val keyboardUp = rememberKeyboardVisible()
        val keyboardTarget = WindowInsets.imeAnimationTarget
        val systemEdges = WindowInsets.systemBars
        val edgeDensity = LocalDensity.current
        val keyboardHeight by remember(keyboardTarget, systemEdges, edgeDensity) { derivedStateOf {
            (keyboardTarget.getBottom(edgeDensity) - systemEdges.getBottom(edgeDensity)).coerceAtLeast(0) / edgeDensity.density
        } }
        val keyboard = LocalSoftwareKeyboardController.current
        val configuration = LocalConfiguration.current
        // Opening Orion shows a clean desktop; windows from last time wait in the taskbar.
        var started by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) { if (!started) { started = true; manager.minimizeAll() } }

        val visible = shell.unminimizedWindows()
        val active = shell.activeWindow?.takeIf { it.ui["min"] != "1" }
        // A reply the owner is looking at is read. Only a finished agent turn counts: failures and
        // interrupted work keep asking until they are dealt with.
        val justRead = active?.takeIf { it.type == WindowType.Agent && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) }?.let { w ->
            shell.jobs.filter { it.windowId == w.id && it.state == OrionJobState.Finished && !it.seen }.map { it.id }
        }.orEmpty()
        LaunchedEffect(justRead) { justRead.forEach(store.jobs::markSeen) }
        // An Android terminal can leave the IME attached when its view is removed. Only
        // release it on the transition to Home, never while typing into a Home overlay.
        val desktopView = LocalView.current
        LaunchedEffect(visible.isEmpty()) {
            if (visible.isEmpty() && keyboardUp && overlayState.value.isEmpty() && !barOpen) {
                com.legion.orion.rebuild.ui.hideKeyboard(desktopView)
            }
        }
        val attention = shell.attention.size

        fun openAgentApp(provider: String) {
            val open = store.state.value.windows.firstOrNull { it.open && it.type == WindowType.AgentApp && it.ui["provider"] == provider }
            if (open != null) manager.focus(open.id)
            else manager.open(WindowType.AgentApp, null, osApps.first { it.id == provider }.label, initialUi = mapOf("provider" to provider))
        }

        /** One step back: a tool to its session, a session to its agent's app, anything else to the desktop. */
        fun stepBack(w: ShellWindow, compact: Boolean) {
            val session = w.ui[FROM_SESSION]?.let { id -> store.state.value.windows.firstOrNull { it.id == id && it.open } }
            val provider = w.ui["provider"]
            manager.minimize(w.id)
            if (compact && w.type != WindowType.Agent && session != null) manager.focus(session.id)
            else if (compact && w.type == WindowType.Agent && Agent.entries.any { it.name == provider }) openAgentApp(provider!!)
        }
        val phoneLayout = when (prefs.layoutMode) {
            DeskLayoutMode.Phone -> true
            DeskLayoutMode.Desk -> false
            DeskLayoutMode.Auto -> DesktopArea(configuration.screenWidthDp.toFloat() / effectiveScale, configuration.screenHeightDp.toFloat() / effectiveScale).let { it.compact || it.height < 480f }
        }

        DesktopBackHandler(overlayState, pickerFor != null || barOpen || active != null) {
            when {
                pickerFor != null -> pickerFor = null
                overlay.isNotEmpty() -> overlay = ""
                barOpen -> barOpen = false
                active != null -> stepBack(active, phoneLayout)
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
                ANDROID_BLENDER_APP -> runCatching { model.openAndroidBlender() }
                    .onSuccess { launchedPackage -> if (launchedPackage == null) overlay = ANDROID_BLENDER_APP }
                    .onFailure { error -> model.notice(error.message ?: "Android could not open Blender.") }
                "Orion" -> overlay = "assistant"
                "custom-api" -> launch(WindowType.Agent, DRIVE_ID, "Orion", false)
                "store" -> overlay = "store"
                "activity" -> overlay = "activity"
                "taskmanager" -> launch(WindowType.TaskManager, null, null, false)
                else -> Agent.entries.firstOrNull { it.name == id }?.let { openAgentApp(it.name) }
            }
        }

        fun focus(w: ShellWindow) { overlay = ""; barOpen = false; manager.focus(w.id) }

        /** Windows tiled together stay a combination in the taskbar until one is closed or taken out of the split. */
        fun groupOf(w: ShellWindow): List<ShellWindow> {
            val id = w.ui["group"]?.takeIf { it.isNotEmpty() } ?: return listOf(w)
            return shell.windows.filter { it.open && it.ui["group"] == id }.takeIf { it.size >= 2 } ?: listOf(w)
        }

        var blockedClose by remember { mutableStateOf(emptySet<String>()) }
        fun requestClose(ids: Set<String>) {
            if (store.state.value.unsavedEditors(ids, model.state.value.sessions).isEmpty()) manager.closeMany(ids)
            else blockedClose = ids
        }
        fun closeWindow(w: ShellWindow) = requestClose(setOf(w.id))
        fun closeGroup(members: List<ShellWindow>) = requestClose(members.mapTo(mutableSetOf()) { it.id })
        DisposableEffect(host, lifecycleState, store, model) {
            val shortcut: () -> Boolean = {
                val editor = store.state.value.activeWindow
                if (editor?.type != WindowType.Editor || editor.ui["min"] == "1" ||
                    overlay.isNotEmpty() || pickerFor != null || blockedClose.isNotEmpty()) false
                else {
                    closeWindow(editor)
                    true
                }
            }
            if (lifecycleState == Lifecycle.State.RESUMED) host?.closeEditorShortcut = shortcut
            onDispose { if (host?.closeEditorShortcut === shortcut) host.closeEditorShortcut = null }
        }
        if (blockedClose.isNotEmpty()) {
            val blocked = shell.unsavedEditors(blockedClose, state.sessions)
            if (blocked.isEmpty()) LaunchedEffect(blockedClose) { blockedClose = emptySet() }
            else EditorCloseGuard(blocked, cancel = { blockedClose = emptySet() }) { selected ->
                // OrionAlert clears blockedClose before dispatching the button action.
                val latest = store.state.value.unsavedEditors(setOf(selected.window.id), model.state.value.sessions)
                    .singleOrNull { it.window.projectId == selected.window.projectId }
                if (latest != null) {
                    switcherMenuWindow = null
                    focus(latest.window)
                    model.selectEditorTab(latest.path, latest.window)
                }
            }
        }
        fun minimize(w: ShellWindow) { manager.minimize(w.id) }
        fun showGroup(members: List<ShellWindow>) { overlay = ""; barOpen = false; members.firstOrNull()?.let { manager.focus(it.id) } }

        fun pairWindows(primary: ShellWindow, partner: ShellWindow, primaryMode: String = "left") {
            manager.pairDesktop(primary.id, partner.id, primaryMode)
        }

        fun changeMode(w: ShellWindow, mode: String) {
            val other = if (mode == "left") "right" else if (mode == "right") "left" else null
            val open = store.state.value.unminimizedWindows()
            val partner = if (other == null) null else groupOf(w).firstOrNull { it.id != w.id }
                ?: open.firstOrNull { it.id != w.id } ?: shell.windows.firstOrNull { it.open && it.id != w.id }
            if (partner != null) pairWindows(w, partner, mode) else manager.setDesktopMode(w, mode)
        }
        fun swapSplit(w: ShellWindow) {
            val pair = shell.desktopPair(w.id) ?: return
            store.change(viewOnly = true) { current -> current.replacePair(pair, pair.swapped(), w.id) ?: current }
        }
        /** Tabs already show the space, so the title only says what is open. */
        fun deckTitle(w: ShellWindow): String = windowTitle(w, state).substringBefore(" — ")
            .let { if (w.type == WindowType.Files && it == "Files") windowTitle(w, state).substringAfter(" — ") else it }

        /** Jump straight into an error log or approval card beside the active Agent in the same project. */
        fun openJobBesideAgent(job: ShellJob) {
            overlay = ""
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

        val spaces = remember(shell.windows, shell.jobs, state.projects) { spacesOf(shell, state.projects) }
        fun spaceOf(id: String) = spaces.firstOrNull { it.id == id }
            ?: Space(id, if (id == DRIVE_ID) "Orion drive" else state.projects.nameOf(id), "~",
                state.projects.firstOrNull { it.id == id }?.root, state.projects.tileColor(id), emptyList(), null)

        /** Starts an app where the user is working. Project tools return to their open window; sessions always start fresh. */
        fun startIn(app: OsApp, space: String, fresh: Boolean = false) {
            overlay = ""
            val type = when (app.id) {
                "files" -> WindowType.Files
                "terminal" -> WindowType.Terminal
                "editor" -> WindowType.Editor
                "browser" -> WindowType.Browser
                "git" -> WindowType.Git
                "build" -> WindowType.Build
                else -> if (Agent.entries.any { it.name == app.id }) WindowType.Agent else return openApp(app.id)
            }
            val tool = type != WindowType.Terminal && type != WindowType.Browser && type != WindowType.Agent
            val existing = if (tool && !fresh) store.state.value.windows.firstOrNull { it.open && it.type == type && it.spaceId == space } else null
            if (existing != null) manager.focus(existing.id)
            else launch(type, space, app.id.takeIf { type == WindowType.Agent }, false)
        }

        fun openSpace(space: Space) {
            overlay = ""
            spaceId = space.id
            start.workIn(space.id)
            val latest = space.windows.firstOrNull()
            if (latest != null) manager.focus(latest.id) else openInSpace = space.id
        }

        fun goHome() { overlay = ""; if (store.state.value.unminimizedWindows().isNotEmpty()) manager.minimizeAll() }

        /** Opens the session at once. Its first message waits in the chat until the agent is connected. */
        fun startSession(begin: SessionStart, from: androidx.compose.ui.geometry.Rect?) {
            val text = begin.text.trim()
            if (text.isEmpty()) return
            val agent = Agent.entries.firstOrNull { it.name == begin.agent }
            val project = begin.project
            if (agent != null && model.worksInOwnScreen(agent)) {
                val window = manager.open(WindowType.Agent, project, agent.label,
                    initialUi = mapOf("provider" to agent.name, "view" to "terminal", "chatPreview" to text.take(120)))
                model.startInOwnScreen(window, agent, text)
                begin.text = ""
                keyboard?.hide()
                return
            }
            val window = manager.open(WindowType.Agent, project, agent?.label ?: "Orion Agent",
                initialUi = mapOf("provider" to (agent?.name ?: "Orion"), "view" to "chat", "chatPreview" to text.take(120)))
            if (agent != null) {
                model.agentDraft(window.id).stageFirst(text)
                FirstMessages.waiting[window.id] = text
                flight.launch(window.id, text, from)
                model.startAgent(window, agent)
            } else model.agentDraft(window.id).stageFirst(text)
            begin.text = ""
            keyboard?.hide()
        }

        /** One view of the current project: the last one used, or a new one. */
        fun openTab(tab: SessionTab, from: ShellWindow) {
            val session = if (from.type == WindowType.Agent) from.id else from.ui[FROM_SESSION]
            if (from.type == tab.type || tab == SessionTab.Preview && from.type == WindowType.Preview) { switcherMenuWindow = from; return }
            val project = from.projectId ?: return
            val last = store.state.value.windows.filter { it.open && it.projectId == project && tab.shows(it) }
            val target = when {
                tab == SessionTab.Chat -> last.firstOrNull { it.id == session } ?: last.firstOrNull()
                from.type == WindowType.Editor && tab == SessionTab.Files -> last.firstOrNull { it.type == WindowType.Files }
                else -> last.firstOrNull()
            }
            if (tab == SessionTab.Chat) { if (target != null) focus(target) else goHome(); return }
            val view = target ?: manager.open(tab.type, project, tab.type.label, background = !phoneLayout)
            if (session != null) manager.saveUi(view.id, mapOf(FROM_SESSION to session))
            // With room for both, a tool opens beside the conversation instead of covering it.
            if (phoneLayout) focus(view) else pairWindows(from, view, "left")
        }

        /** Any Orion app from inside a session. Back returns to the session. */
        fun openFromSession(app: OsApp, session: String) {
            val from = store.state.value.windows.firstOrNull { it.id == session && it.open } ?: return openApp(app.id)
            val space = from.projectId
            if (app.id in spaceApps && space != null) startIn(app, space) else openApp(app.id)
            val shown = store.state.value.activeWindow?.takeIf { it.id != from.id && it.type != WindowType.Agent && it.type != WindowType.AgentApp } ?: return
            manager.saveUi(shown.id, mapOf(FROM_SESSION to session))
            if (!phoneLayout) pairWindows(from, shown, "left")
        }

        fun reviewJob(job: ShellJob) {
            if (job.input == JobInput.Review || job.input == JobInput.AgentReview) {
                if (manager.openReview(job) != null) overlay = "activity"
            } else manager.openJob(job.id)
        }

        // Window shortcuts. They arrive from the activity itself, so they work whatever has the keyboard.
        // Android keeps some Windows-key combinations, so each one also works with Ctrl+Alt.
        fun deskKey(ev: androidx.compose.ui.input.key.KeyEvent): Boolean {
            if (!(ev.isMetaPressed && !ev.isCtrlPressed && !ev.isAltPressed || ev.isCtrlPressed && ev.isAltPressed && !ev.isMetaPressed)) return false
            val first = ev.nativeKeyEvent.repeatCount == 0
            fun beside(side: String) {
                val window = active ?: return
                val partner = visible.firstOrNull { it.id != window.id } ?: shell.windows.firstOrNull { it.open && it.id != window.id }
                if (partner != null) pairWindows(window, partner, side)
            }
            return when (ev.key) {
                Key.Spacebar -> { overlay = "search"; true }
                Key.A -> { overlay = "assistant"; true }
                Key.Tab -> { switcherFilter = "All"; overlay = "switcher"; true }
                Key.K -> { overlay = "shortcuts"; true }
                Key.D -> { if (first) manager.minimizeAll(); true }
                Key.T -> { if (first) openApp("terminal"); true }
                Key.E -> { if (first) openApp("files"); true }
                Key.W -> if (active == null) false else { if (first) closeWindow(active); true }
                Key.M -> if (active == null) false else { minimize(active); true }
                Key.N -> if (active == null) false else { if (first) openApp(if (active.appId() == "Orion") "custom-api" else active.appId()); true }
                Key.DirectionUp -> if (active == null) false else { manager.setDesktopMode(active, "max"); true }
                Key.DirectionDown -> if (active == null) false else { manager.setDesktopMode(active, "float"); true }
                Key.DirectionLeft -> if (active == null) false else { beside("left"); true }
                Key.DirectionRight -> if (active == null) false else { beside("right"); true }
                else -> false
            }
        }
        val latestDeskKey by rememberUpdatedState<(androidx.compose.ui.input.key.KeyEvent) -> Boolean>(::deskKey)
        DisposableEffect(host) {
            val keys: (android.view.KeyEvent) -> Boolean = { latestDeskKey(androidx.compose.ui.input.key.KeyEvent(it)) }
            host?.deskKeys = keys
            onDispose { if (host?.deskKeys === keys) host.deskKeys = null }
        }

        val largeDesk = OverviewCache.eligible(
            com.legion.orion.rebuild.runtime.WorkstationBudget.profile, shell.openWindows.size,
            lifecycleState == Lifecycle.State.RESUMED && shell.jobs.none { it.active }
        ) && rememberTextureBudget()
        val glassBackdrop = rememberGlassBackdrop()

        // The switcher is opaque. Preserve window layout and live sessions but skip
        // compositing the launcher, glass and windows underneath it.
        BoxWithConstraints(Modifier.fillMaxSize().testTag("orion-desktop").graphicsLayer {
            alpha = if (overlayState.value == "switcher") 0f else 1f
        }.background(Color.Black).onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (host?.captureOpeningKey(ev.nativeKeyEvent) == true) return@onPreviewKeyEvent true
            when {
                ev.isCtrlPressed && ev.isShiftPressed && !ev.isAltPressed && !ev.isMetaPressed && ev.key == Key.A ->
                    host?.askOrionShortcut?.invoke() == true
                ev.isAltPressed && !ev.isCtrlPressed && ev.key == Key.Tab -> { switcherFilter = "All"; overlay = "switcher"; true }
                ev.isCtrlPressed && ev.isShiftPressed && !ev.isAltPressed && !ev.isMetaPressed &&
                    ev.key == Key.W && ev.nativeKeyEvent.repeatCount == 0 -> host?.closeEditorShortcut?.invoke() == true
                else -> false
            }
        }) {
            val area = DesktopArea(
                width = maxWidth.value,
                height = maxHeight.value,
                forceDesk = prefs.layoutMode == DeskLayoutMode.Desk,
            )
            // A dialog can shrink the activity without reporting IME insets to it. Freeze only
            // the background launcher while a sheet is open. Window/split bounds stay live.
            var restingHeight by remember(area.width, configuration.orientation, prefs.layoutMode) {
                mutableFloatStateOf(area.height)
            }
            val covered = keyboardUp || otherOverlay.isNotEmpty() || pickerFor != null
            if (!covered && restingHeight != area.height) SideEffect { restingHeight = area.height }
            val launcherArea = if (covered) area.copy(height = maxOf(restingHeight, area.height)) else area
            val landscapePhone = prefs.layoutMode == DeskLayoutMode.Auto && area.width >= 600f && launcherArea.height < 480f
            val compact = when (prefs.layoutMode) {
                DeskLayoutMode.Phone -> true
                DeskLayoutMode.Desk -> false
                DeskLayoutMode.Auto -> area.compact || landscapePhone
            }
            val phoneHeader = compact || landscapePhone
            val grouped = phoneHeader && launcherArea.stacked && launcherArea.height >= 530f && area.width >= 300f
            val topBarVisible = !compact && !landscapePhone && area.height >= 360f
            val dockVisible = !compact && !landscapePhone && prefs.dockPinned && !keyboardUp && area.height >= 460f
            LaunchedEffect(dockVisible) { if (dockVisible) barOpen = false }
            var dockHeightPx by remember { mutableIntStateOf(0) }
            val deskTopInset = if (topBarVisible) 34f else 0f
            val deskBottomInset = if (dockVisible) with(LocalDensity.current) { dockHeightPx.toDp().value } else 0f
            val windowArea = area.copy(height = (area.height - deskTopInset - maxOf(deskBottomInset, keyboardHeight)).coerceAtLeast(0f))
            // A chat reaches down behind its views and the keyboard and moves only its composer.
            val chatArea = windowArea.copy(height = (area.height - deskTopInset - deskBottomInset).coerceAtLeast(0f))
            fun glides(w: ShellWindow) = w.desktopMode(compact) == "max" && (w.type == WindowType.AgentApp ||
                w.type == WindowType.Agent && w.ui["view"] == "chat" && w.ui["provider"] != "Orion" && w.projectId != null)
            /** The view of a session this window shows, or null for an app opened on its own. */
            fun sessionTab(w: ShellWindow): SessionTab? = SessionTab.of(w)?.takeIf {
                if (w.type == WindowType.Agent) w.projectId != null && w.ui["provider"] != "Orion"
                else compact && w.desktopMode(compact) == "max" && shell.windows.any { it.open && it.id == w.ui[FROM_SESSION] }
            }

            val stacked = if (configuration.screenWidthDp > 0 && configuration.screenHeightDp > 0)
                configuration.screenHeightDp > configuration.screenWidthDp else windowArea.stacked
            val displayDensity = LocalDensity.current.density
            val measuredSpace = hostDisplay?.let {
                WindowSpace(windowArea, displayDensity, it, (deskTopInset * displayDensity).roundToInt(), compact, stacked)
            }
            val assistantOpen = otherOverlay == "assistant"
            androidx.compose.runtime.SideEffect {
                assistantWindows.updateSpace(measuredSpace, keyboardUp || assistantOpen, keyboardUp)
            }
            // Rotation can recreate the controller while the assistant sheet is still open.
            // Wait for keyboard and inset animations to settle before accepting its new area.
            if (assistantOpen && !keyboardUp && measuredSpace != null) {
                LaunchedEffect(assistantWindows, measuredSpace) {
                    kotlinx.coroutines.delay(350)
                    assistantWindows.recoverAfterRotation(measuredSpace)
                }
            }

            val splitStarts = shell.windows.filter { it.open && it.ui["mode"] == "left" }
                .mapNotNull { w -> w.ui["group"]?.takeIf(String::isNotEmpty)?.let { it to w } }.toMap()
            val stack = DesktopStack(visible, compact)
            val coverId = stack.coverId
            var coverSettled by remember(coverId) { mutableStateOf(false) }
            // Compact maximized windows fill the entire desktop once their transition settles.
            val desktopCovered = compact && coverId != null && coverSettled && !barOpen &&
                otherOverlay.isEmpty() && pickerFor == null

            LaunchedEffect(active?.spaceId) { active?.let { spaceId = it.spaceId } }
            val sessionActions = remember(manager) { SessionActions(
                open = { focus(it) },
                pin = { manager.pin(it.id) },
                rename = { renaming = it },
                archive = { w -> manager.saveUi(w.id, mapOf(SESSION_ARCHIVED to "1")); requestClose(setOf(w.id)) },
            ) }
            val homeActions = rememberLatest(HomeActions(
                sessions = sessionActions,
                menu = { agent -> buildList {
                    add(OrionMenuAction("Ask Orion", { overlay = "assistant" }, OrionIcons.AgentOrion))
                    add(OrionMenuAction("Agents and plugins", { overlay = "store-agents" }, OrionIcons.AgentTools))
                    add(OrionMenuAction("Activity", { overlay = "activity" }, OrionIcons.Activity))
                    if (rendered.windows.any { it.isSession && !it.open && it.ui[SESSION_ARCHIVED] == "1" && it.ui["provider"] == agent })
                        add(OrionMenuAction("Archived sessions", { archivedFrom = agent }, OrionIcons.Archive))
                    add(OrionMenuAction("Settings", { openApp("settings") }, OrionIcons.Settings))
                } },
                search = { overlay = "search" },
                ask = { overlay = "assistant" },
                start = ::startSession,
                newProject = { onCreateProject(null) },
                folders = folders,
                openFolder = openFolder,
                review = ::reviewJob,
                activity = { overlay = "activity" },
                restart = { jobs -> jobs.forEach(onRecover) },
                dismissInterrupted = { manager.dismissInterrupted(rendered.jobs) },
                retrySetup = { model::prepare.takeIf { state.setupFailed } },
            )) { latest -> HomeActions(sessionActions, { latest().menu(it) }, { latest().search() }, { latest().ask() },
                { begin, from -> latest().start(begin, from) }, {}, { latest().newProject() }, { latest().folders() },
                { latest().openFolder(it) }, { latest().review(it) }, { latest().activity() }, { latest().restart(it) }, { latest().dismissInterrupted() }, { latest().retrySetup() }) }

            // The desktop waits just behind a full-screen window, so going home is one movement and not a new screen.
            // While it is covered it keeps its last picture instead of following every change.
            val behind = compact && coverId != null
            val push = animateFloatAsState(if (behind) 1f else 0f, OrionMotion.enter(220), label = "Desktop behind")
            val kept = remember { arrayOfNulls<ShellState>(1) }
            if (!desktopCovered || kept[0] == null) kept[0] = shell
            val deskShell = kept[0] ?: shell
            Box(Modifier.fillMaxSize().graphicsLayer {
                translationX = if (desktopCovered) size.width * 2f else 0f
                val scale = 1f - push.value * .05f
                scaleX = scale; scaleY = scale
            }.then(if (behind) Modifier.clearAndSetSemantics {}
                .focusProperties { enter = { FocusRequester.Cancel } }.focusGroup() else Modifier)) {
                Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .requiredHeight(launcherArea.height.dp)) {
                    HomeWallpaper(Modifier.matchParentSize().glassBackdrop(glassBackdrop), covered = { push.value })
                    Column(Modifier.fillMaxSize()) {
                        Spacer(Modifier.height((if (phoneHeader) 60f else deskTopInset).dp))
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            if (!phoneHeader && prefs.showWidgets && windowArea.width >= 420f) {
                                val railWidth = if (windowArea.width < 540f) 156.dp else 216.dp
                                DeskWidgetsRail(deskShell, state, prefs, Modifier.width(railWidth).fillMaxHeight()
                                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp), onOpenActivity = { overlay = "activity" })
                            }
                            DesktopIcons(
                                area = launcherArea,
                                shell = deskShell,
                                apps = apps,
                                grouped = grouped,
                                shortScreen = phoneHeader && !grouped,
                                bar = { place -> WhoBar(start, state.projects, homeActions, place) },
                                typing = keyboardUp && active == null && otherOverlay.isEmpty(),
                                resume = ::focus,
                                allWindows = { switcherFilter = "All"; overlay = "switcher" },
                                search = { overlay = "search" },
                                another = { app -> Agent.entries.firstOrNull { it.name == app.id }
                                    ?.let { overlay = ""; launch(WindowType.Agent, null, it.name, false) } ?: openApp(app.id) },
                                open = ::openApp,
                                restart = onRecover,
                                review = { overlay = "activity" },
                                dismissAll = { manager.dismissInterrupted(rendered.jobs) },
                                plan = model.plans.plan.collectAsStateWithLifecycle().value,
                                planWorking = deskShell.windows.any { w -> w.isAssistantWindow && deskShell.jobs.any { it.windowId == w.id && it.active } },
                                carryOn = { model.plans.wanted = true; overlay = "assistant" },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        if (dockVisible) Spacer(Modifier.height(deskBottomInset.dp))
                    }
                    if (phoneHeader) HomeHeader(
                        openCount = deskShell.openWindows.size,
                        attention = deskShell.attention.size,
                        inlineAssistant = !grouped,
                        onSearch = { overlay = "search" },
                        onAssistant = { overlay = "assistant" },
                        onOpen = ::openApp,
                        onWindows = { switcherFilter = "All"; overlay = "switcher" },
                        onActivity = { overlay = "activity" },
                    )
                }
            }

            Box(Modifier.fillMaxSize().padding(top = deskTopInset.dp).clipToBounds()) {
                    val onScreen = stack.onScreen
                    val onScreenIds = stack.ids
                    val visibleIds = visible.mapTo(mutableSetOf()) { it.id }
                    var previousFrames by remember { mutableStateOf(emptyList<ShellWindow>()) }
                    val underlay = if (coverId != null && !coverSettled) previousFrames.firstOrNull {
                        it.id in visibleIds && it.id !in onScreenIds
                    } else null
                    // Recently used windows stay composed but undrawn, so returning to one moves a layer
                    // instead of rebuilding its screen. Never instantiate a window that was only restored from disk.
                    val parked = if (compact && !keyboardUp) shell.windows.filter { candidate ->
                        candidate.id !in onScreenIds && candidate.id != underlay?.id && candidate.keepsWarm() &&
                            previousFrames.any { it.id == candidate.id }
                    }.take(warmWindows) else emptyList()
                    val exiting = previousFrames.filter { old ->
                        old.id !in visibleIds && parked.none { it.id == old.id }
                    }.take(2)
                    val frames = exiting + onScreen + listOfNotNull(underlay) + parked
                    SideEffect { if (previousFrames != frames) previousFrames = frames }

                    val waitingElsewhere = shell.attention.any { it.state == OrionJobState.NeedsYou && it.windowId != active?.id }
                    val lastActive = remember { arrayOfNulls<String>(1) }
                    // Another session is pushed in from the right. Another view of the same project only fades.
                    val lastSpace = remember { arrayOfNulls<String>(1) }
                    val direction = remember(active?.id) {
                        val place = active?.let { if (it.type == WindowType.AgentApp) "app" else it.spaceId }
                        val from = lastActive[0]
                        val samePlace = lastSpace[0] == place
                        lastActive[0] = active?.id
                        lastSpace[0] = place
                        // From the desktop a window grows out of it. Between two windows it is pushed, or fades within a project.
                        if (from == null || active == null) 2 else if (samePlace) 0 else 1
                    }
                    val team = active?.let(::groupOf).orEmpty()
                    val splitStart = team.firstOrNull { it.ui["mode"] == "left" }
                        ?.takeIf { team.size == 2 && team.all { member -> onScreen.any { it.id == member.id } } }
                    val keyboardSplit = splitStart != null && keyboardUp && (stacked || windowArea.height < 180f)
                    val splitPair = if (splitStart == null) null else shell.focusedPair()
                    val selectedGroup = splitPair?.group
                    var draggingSplit by remember(splitPair, windowArea, stacked) { mutableStateOf<Float?>(null) }
                    fun shareFor(w: ShellWindow): Float {
                        val group = w.ui["group"]
                        val stored = splitStarts[group]?.ui?.get("splitShare")?.toFloatOrNull() ?: .5f
                        return windowArea.splitShare(stacked, if (group == selectedGroup) draggingSplit ?: stored else stored)
                    }

                    // The last frame of a window is still on screen when it is left. That is its picture in All windows.
                    val choosing = overlayState.value == "switcher"
                    DisposableEffect(onScreenIds, choosing) {
                        val leaving = if (choosing) emptySet() else onScreenIds.toSet()
                        onDispose { host?.window?.let { WindowShots.take(it, leaving) } }
                    }
                    val openIds = remember(shell.windows) { shell.windows.filter { it.open }.mapTo(mutableSetOf()) { it.id } }
                    LaunchedEffect(openIds) { WindowShots.retain(openIds) }
                    // Chats from before sessions had names get theirs from their first message, once.
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(2_500)
                        store.state.value.windows.filter { it.isSession && it.ui["chatPreview"].isNullOrBlank() && it.ui["provider"] != "Orion" }.take(60).forEach { old ->
                            model.savedChat(old.id).firstNotNullOfOrNull { (it as? com.legion.orion.rebuild.ui.UserMessage)?.text?.trim()?.takeIf(String::isNotBlank) }
                                ?.let { manager.saveUi(old.id, mapOf("chatPreview" to it.take(120))) }
                        }
                    }

                    frames.asReversed().forEach { w ->
                        key(w.id) {
                            val interactive = w.id in onScreenIds
                            val shown = interactive || w.id == underlay?.id
                            val inKeyboardSplit = keyboardSplit && team.any { it.id == w.id }
                            val focused = w.id == active?.id
                            WindowFrame(
                                w = w,
                                checkFrame = assistantWindows.pending?.takeIf {
                                    interactive && it.watches(w.id) && it.space == measuredSpace
                                },
                                shown = shown,
                                parked = w in parked,
                                interactive = interactive,
                                covering = w.id == coverId,
                                active = focused,
                                area = if (glides(w)) chatArea else windowArea,
                                usableHeight = windowArea.height,
                                compact = compact,
                                stacked = stacked,
                                splitShare = shareFor(w),
                                keyboardBounds = if (inKeyboardSplit)
                                    windowArea.keyboardTile(first = w.id == splitStart?.id, focused = focused) else null,
                                title = windowTitle(w, state),
                                job = shell.jobFor(w),
                                direction = direction,
                                accent = state.projects.tileColor(w.projectId),
                                isSplit = groupOf(w).size > 1,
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
                                onMode = { mode -> changeMode(w, mode) },
                                onBounds = { manager.saveUi(w.id, it) },
                                onMenu = { switcherMenuWindow = w },
                            ) {
                                Box(Modifier.fillMaxSize().onGloballyPositioned { at ->
                                    if (interactive) at.boundsInWindow().let { WindowShots.placed(w.id, it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }
                                }) { holder.SaveableStateProvider(w.id) {
                                    val openBeside by rememberUpdatedState<(WindowType) -> Unit> { type ->
                                        val projectId = w.projectId ?: DRIVE_ID
                                        val companion = shell.windows.firstOrNull { it.open && it.id != w.id &&
                                            it.type == type && it.projectId == projectId && type != WindowType.Terminal }
                                            ?: manager.open(type, projectId, background = true)
                                        pairWindows(w, companion)
                                    }
                                    val actions = remember(w.id, w.projectId, w.ui["provider"]) {
                                        ProjectActions(pickAgent = { pickerFor = w.pickerOrigin() }, openBeside = { openBeside(it) })
                                    }
                                    // Only surfaces that own an external renderer observe switcher visibility.
                                    val renderVisible = interactive && (when (w.type) {
                                        WindowType.Preview, WindowType.Browser, WindowType.Desktop, WindowType.TaskManager ->
                                            overlayState.value != "switcher"
                                        else -> true
                                    }) &&
                                        lifecycleState.isAtLeast(Lifecycle.State.STARTED)
                                    CompositionLocalProvider(LocalProjectFrame provides true, LocalProjectActions provides actions,
                                        LocalLaunch provides launcher, LocalWindowRenderVisible provides renderVisible) {
                                        val nav = when {
                                            w.desktopMode(compact) == "float" -> null
                                            splitStart != null && splitStart.id != w.id -> null
                                            else -> ShellNav(waitingElsewhere, { switcherMenuWindow = w }) { stepBack(w, compact) }
                                        }
                                        val provider = w.ui["provider"].orEmpty()
                                        val app = Agent.entries.firstOrNull { it.name == provider }?.takeIf {
                                            w.type == WindowType.AgentApp || w.type == WindowType.Agent && w.projectId != null }
                                        val appActions = remember(homeActions, w.id, provider) { homeActions.within {
                                            if (app != null) openAgentApp(provider) } }
                                        val appList = rememberLazyListState()
                                        val desk: (() -> Unit)? = if (nav == null) null else ({ manager.minimize(w.id) })
                                        CompositionLocalProvider(LocalSendFlight provides flight, LocalShellNav provides nav) {
                                            SessionFrame(sessionTab(w), keyboardUp && focused, glides(w),
                                                open = { tab -> openTab(tab, w) },
                                                hold = { tab -> switcherMenuWindow = shell.windows.firstOrNull {
                                                    it.open && it.projectId == w.projectId && tab.shows(it) } ?: w },
                                                apps = { appsFrom = if (w.type == WindowType.Agent) w.id else w.ui[FROM_SESSION] ?: w.id },
                                                sidebar = if (app == null || w.type == WindowType.AgentApp) null else ({
                                                    AgentSidebar(provider, shell, state.projects, state.ready, state.setup, appList, appActions, w.id, desk)
                                                })) {
                                                if (w.type == WindowType.AgentApp) {
                                                    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
                                                    LaunchedEffect(focused) { if (focused) model.refreshProviderReadiness() }
                                                    val unsigned = Agent.entries.firstOrNull { it.name == provider && readiness[it]?.saved == false }
                                                    val begin = rememberSessionStart(provider)
                                                    var takenAt by rememberSaveable(w.id) { mutableStateOf("") }
                                                    LaunchedEffect(w.ui[START_AT]) {
                                                        val at = w.ui[START_AT].orEmpty()
                                                        if (at.isNotEmpty() && at != takenAt) { takenAt = at; w.ui[START_PROJECT]?.let(begin::workIn) }
                                                    }
                                                    AgentAppHome(provider, shell, state.projects, state.ready,
                                                        state.setup, begin, appList, homeActions, keyboardUp && focused, desk,
                                                        signIn = unsigned?.let { agent -> { model.startSignIn(agent, manager.open(WindowType.Agent, DRIVE_ID, "Agents")) } })
                                                }
                                                else WithHeader(w, windowTitle(w, state).substringBefore(" — "),
                                                    w.projectId?.let { state.projects.nameOf(it) }) {
                                                    windowContent(w, ::closeWindow) {
                                                        manager.focus(w.id)
                                                        barOpen = false
                                                        overlay = "assistant"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } }
                            }
                        }
                    }

                    if (splitStart != null && splitPair != null && !keyboardUp) {
                        key(splitPair, windowArea, stacked) {
                            DesktopSplitHandle(windowArea, stacked, shareFor(splitStart),
                                onDrag = { draggingSplit = it },
                                onSave = { fraction ->
                                    store.change(viewOnly = true) { current ->
                                        current.replacePair(splitPair, splitPair.ratio(fraction)) ?: current
                                    }
                                    draggingSplit = null
                                })
                        }
                    }
            }

            if (topBarVisible) DeskTopMenuBar(shell, active?.let { windowTitle(it, state) } ?: "Desktop",
                onSearch = { overlay = "search" }, onActivity = { overlay = "activity" })
            val pressWindow: (List<ShellWindow>) -> Unit = { members ->
                val shown = members.all { it.ui["min"] != "1" } && members.any { it.id == active?.id }
                if (shown) { barOpen = false; members.firstOrNull()?.let { manager.minimize(it.id) } } else showGroup(members)
            }
            if (!keyboardUp && dockVisible) DeskPinnedDock(
                backdrop = glassBackdrop, shell = shell, active = active, attention = attention, prefs = prefs, groups = ::groupOf,
                onSearch = { overlay = "search" },
                onAssistant = { overlay = "assistant" },
                onDesktop = { manager.minimizeAll() },
                onSwitcher = { filter -> switcherFilter = filter; overlay = "switcher" },
                onWindow = pressWindow, onApp = ::openApp, onClose = ::closeGroup,
                onControl = { overlay = "control" },
                onActivity = { overlay = "activity" },
                onReturn = { manager.returnToPoint() },
                modifier = Modifier.onSizeChanged { dockHeightPx = it.height },
            ) else if (!keyboardUp) EdgeBar(
                backdrop = glassBackdrop, shell = shell, active = active, open = barOpen, setOpen = { barOpen = it },
                compact = compact, attention = attention,
                onSearch = { barOpen = false; overlay = "search" },
                onAssistant = { barOpen = false; overlay = "assistant" },
                onDesktop = { barOpen = false; manager.minimizeAll() },
                onSwitcher = { filter -> barOpen = false; switcherFilter = filter; overlay = "switcher" },
                onWindow = pressWindow, groups = ::groupOf, onApp = ::openApp, onClose = ::closeGroup,
                onControl = { barOpen = false; overlay = "control" },
                onActivity = { barOpen = false; overlay = "activity" },
                onReturn = { barOpen = false; manager.returnToPoint() },
            )
            SendFlightLayer(flight)
        }

        when (otherOverlay) {
            "search" -> CommandPalette(
                space = spaceOf(active?.spaceId ?: spaceId),
                spaces = spaces,
                windows = shell.openWindows,
                apps = allSearchableApps,
                folders = folders,
                windowName = ::deckTitle,
                canRun = state.ready,
                hasDraft = drafts.current.value.isNotEmpty() || drafts.staging || drafts.temporary,
                focus = ::focus,
                openApp = { app ->
                    // Inside a space, a searched app opens right there.
                    if (active != null && app.id in spaceApps) startIn(app, active.spaceId) else openApp(app.id)
                },
                openSpace = ::openSpace,
                openFolder = { rel ->
                    overlay = ""
                    openFolder(rel)?.let { id -> spaceId = id; openInSpace = id }
                },
                openFile = { space, path ->
                    overlay = ""
                    state.projects.firstOrNull { it.id == space.id }?.let { model.openFileInEditor(path, active, projectOverride = it) }
                },
                runCommand = { space, line ->
                    overlay = ""
                    state.projects.firstOrNull { it.id == space.id }?.let { model.runDeskCommand(it, line) }
                },
                newSpace = { overlay = ""; onCreateProject(null) },
                ask = { text ->
                    if (text.isNotEmpty()) drafts.offerSearch(text, prefs.draftDestination(store.state.value))
                    overlay = "assistant"
                },
                dismiss = { overlay = "" },
            )
            "assistant" -> androidx.compose.runtime.key(drafts.current) {
                DisposableEffect(overlayState, drafts) {
                    onDispose {
                        // A configuration change disposes the surface but keeps the same overlay.
                        if (overlayState.value != "assistant") {
                            drafts.clearProjectFlow()
                            drafts.handoff?.let(drafts::endHandoff)
                        }
                    }
                }
                SystemAssistantSheet(
                    composer = drafts.current,
                    drafts = drafts,
                    currentDestination = { prefs.draftDestination(store.state.value) },
                    selectConversation = { choice -> prefs.selectConversation(choice) { store.state.value } },
                    otherDraft = if (drafts.hasOther) drafts::switch else null,
                    createProjectDraft = stage@{ draft, receipt ->
                        if (!prefs.projectReviewCurrent(draft) ||
                            model.state.value.projects.singleOrNull { it.id == draft.project.id } != draft.project) return@stage false
                        val agent = Agent.entries.firstOrNull { it.name == draft.provider }
                        val window = manager.open(WindowType.Agent, draft.project.id, agent?.label ?: "Orion Agent",
                            initialUi = draft.windowUi())
                        model.stageAssistantDraft(window, prefs.customAgent, draft.project, draft.text,
                            receipt.bind(prefs.draftDestination(window)), selection = prefs)
                        true
                    },
                    shell = shell,
                    state = state,
                    model = model,
                    prefs = prefs,
                    openApp = ::openApp,
                    draftTask = { agent, prompt, receipt ->
                        val window = manager.open(WindowType.Agent, if (agent == null) DRIVE_ID else null,
                            agent?.label ?: "Orion Agent", initialUi = mapOf(
                                "provider" to (agent?.name ?: "Orion"), ASSISTANT_ORIGIN to "1"))
                        model.stageAssistantDraft(window, prefs.customAgent, null, prompt,
                            receipt.bind(prefs.draftDestination(window)), selection = prefs)
                    },
                    openUnconfirmed = recover@{ failed ->
                        // Focus only. Never resubmit, select a new provider or clear the source.
                        if (!prefs.providerReviewCurrent(failed.provider, failed.connectionRevision)) return@recover false
                        synchronized(store) {
                            val target = failed.recoveryWindow(store.state.value) ?: return@recover false
                            // Staging can itself reopen an archived chat. Recovery only focuses it.
                            if (prefs.draftDestination(target) != failed.copy(route = target.chatRoute)) return@recover false
                            manager.focus(target.id)
                            true
                        }
                    },
                    handoffTask = handoff@{ source, destination, prompt, project, receipt ->
                        val provider = prefs.assistantProvider
                        if (destination == provider || prompt.isBlank() ||
                            store.state.value.assistantTarget(provider, source) == null) return@handoff false
                        val agent = Agent.entries.firstOrNull { it.name == destination }
                        if (agent == null && destination != "Orion") return@handoff false
                        if (project != null && (project.id != source.assistantProjectId ||
                            !project.supportsProvider(destination) ||
                            model.state.value.projects.singleOrNull { it.id == project.id } != project)) return@handoff false
                        val projectId = project?.id ?: if (agent == null) DRIVE_ID else null
                        val window = manager.open(WindowType.Agent, projectId,
                            agent?.label ?: "Orion Agent", initialUi = handoffUi(source, destination, project))
                        model.stageAssistantDraft(window, prefs.customAgent, project, prompt, StageReceipt { result, _ ->
                            receipt(window.id.takeIf { result == StageResult.Saved })
                        })
                    },
                    resumeTask = resume@{ target, prompt, receipt ->
                        val provider = prefs.assistantProvider
                        if (!prefs.providerReviewCurrent(provider, null) ||
                            !prefs.selectedReviewCurrent(provider, target.id) ||
                            store.state.value.assistantTarget(provider, target) == null) return@resume false
                        if (prompt.isNotEmpty()) {
                            val project = model.state.value.projects.singleOrNull { it.id == target.assistantProjectId }
                            if (provider == "Orion" && target.assistantProjectId != null &&
                                (project == null || !project.supportsProvider(provider))) return@resume false
                            if (!model.stageAssistantDraft(target, prefs.customAgent, project, prompt, checkNotNull(receipt),
                                    existing = true, selection = prefs)) return@resume false
                        } else if (prefs.assistantSelection(provider) != target.id) {
                            frameScope.launch {
                                prefs.selectConversation(ConversationSelection(target)) { store.state.value }
                            }
                        }
                        manager.focus(target.id)
                        true
                    },
                    openFolderRel = { rel ->
                        overlay = ""
                        openFolder(rel)?.let { launch(WindowType.Files, it, null, false) }
                    },
                    showDesktop = { manager.minimizeAll() },
                    openSwitcher = { switcherFilter = "All"; overlay = "switcher" },
                    openActivity = { page -> overlay = page.overlay },
                    openControl = { overlay = "control" },
                    assistantWindows = assistantWindows,
                    openNewProject = { name -> overlay = ""; onCreateProject(name) },
                    openReview = manager::openReview,
                    stopReviewedJob = store.jobs::stopReviewed,
                    stopBatch = store.jobs::stopBatch,
                    dismiss = { drafts.resetEmpty(); overlay = "" },
                )
            }
            "workbench" -> WorkbenchFolderSheet(
                workbenchApps = workbenchApps,
                prefs = prefs,
                onOpen = { app -> overlay = ""; openLinuxApp(app) },
                dismiss = { overlay = "" },
            )
            ANDROID_BLENDER_APP -> OrionSheet("Blender for Android", { overlay = "" }) {
                Text("Install Blender’s experimental Android demo, then open it from Orion Home. It runs in its own Android window.",
                    style = OrionType.secondary)
                PillButton("Get Android demo", {
                    overlay = ""
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AndroidBlender.DEMO_PAGE))) }
                        .onFailure { model.notice("Android could not open the Blender download page.") }
                }, style = PillStyle.Primary)
            }
            "shortcuts" -> ShortcutsSheet { overlay = "" }
            "control" -> ControlCenter(shell, store, prefs, { overlay = "" }, { overlay = "activity" }, { openApp("taskmanager") }, { openApp("settings") })
            ActivityPage.Attention.overlay, ActivityPage.Running.overlay, ActivityPage.History.overlay -> ActivitySheet(
                shell = shell,
                projects = state.projects,
                initial = ActivityPage.entries.first { it.overlay == otherOverlay }.tab,
                dismiss = { overlay = "" },
                show = { job ->
                    if (job.input == com.legion.orion.rebuild.shell.JobInput.Review ||
                        job.input == com.legion.orion.rebuild.shell.JobInput.AgentReview) {
                        manager.openReview(job).also { if (it == null) overlay = "" }
                    } else {
                        overlay = ""
                        manager.openJob(job.id)
                        null
                    }
                },
                openBesideAgent = ::openJobBesideAgent,
                respond = { job, response -> job.requestId?.let { store.jobs.respond(job.id, response, it) } == true },
                onReturn = { overlay = ""; manager.returnToPoint() },
                restart = onRecover,
                dismissAllInterrupted = {
                    manager.dismissInterrupted(rendered.jobs)
                    rendered.jobs.filter { it.state == OrionJobState.Failed && !it.seen }.forEach { store.jobs.markSeen(it.id) }
                },
            )
            "store", "store-agents" -> OrionAppStoreSheet(
                startTab = if (otherOverlay == "store-agents") 1 else 0,
                shell = shell,
                model = model,
                linuxApps = linuxApps,
                onOpenLinuxApp = openLinuxApp,
                onOpenTool = { type, pid, provider -> launch(type, pid, provider, false) },
                onOpenOrionAgent = { openApp("Orion") },
                onOpenAndroidBlender = { openApp(ANDROID_BLENDER_APP) },
                dismiss = { overlay = "" },
            )
        }

        OverviewLayer(overlayState,
            largeDesk = largeDesk,
            allowCache = (visible.isEmpty() || largeDesk) && shell.jobs.none { it.active } && switcherFilter == "All" &&
                lifecycleState == androidx.lifecycle.Lifecycle.State.RESUMED,
        ) { customize ->
            ShellOverview(
                shell = shell,
                projects = state.projects,
                sessions = state.sessions,
                chatForWindow = model::chat,
                focusSearch = false,
                open = { w -> focus(w) },
                menu = { w -> switcherMenuWindow = w },
                closeWindow = { w -> closeWindow(w) },
                closeMany = ::requestClose,
                launch = { overlay = "search" },
                done = { overlay = "" },
                readJobLog = model::jobLog,
                initialFilter = switcherFilter,
                onCustomize = customize,
                onReturn = { overlay = ""; manager.returnToPoint() },
            )
        }

        switcherMenuWindow?.let { opened ->
            val w = shell.windows.firstOrNull { it.id == opened.id && it.open }
            if (w == null) LaunchedEffect(opened) { switcherMenuWindow = null }
            else {
                fun act(block: () -> Unit) { switcherMenuWindow = null; overlay = ""; block() }
                val members = groupOf(w)
                WindowSheet(w, deckTitle(w), spaceOf(w.spaceId).name, split = members.size > 1,
                    stacked = configuration.screenHeightDp > configuration.screenWidthDp, compact = phoneLayout,
                    candidates = shell.openWindows.filter { other -> members.none { it.id == other.id } }
                        .sortedBy { if (it.spaceId == w.spaceId) 0 else 1 },
                    name = { other -> deckTitle(other) + if (other.spaceId == w.spaceId) "" else "  ·  " + spaceOf(other.spaceId).name },
                    actions = WindowSheetActions(
                        mode = { mode -> act { changeMode(w, mode) } },
                        swap = { act { swapSplit(w) } },
                        beside = { other -> act { pairWindows(w, other, "left") } },
                        another = { act { appFor(w).let { app -> if (app.id in spaceApps) startIn(app, w.spaceId, fresh = true)
                            else openApp(if (app.id == "Orion") "custom-api" else app.id) } } },
                        agents = w.pickerOrigin()?.let { origin -> { act { pickerFor = origin } } },
                        ask = { act { manager.focus(w.id); overlay = "assistant" } },
                        pin = { act { manager.pin(w.id) } },
                        minimize = { act { minimize(w) } },
                        close = { act { closeWindow(w) } },
                    ),
                    dismiss = { switcherMenuWindow = null })
            }
        }
        renaming?.let { w ->
            com.legion.orion.rebuild.ui.TextPrompt("Rename session", "Name", "Rename", { renaming = null }, initial = w.sessionTitle) { title ->
                manager.rename(w.id, title.trim().take(80))
                manager.saveUi(w.id, mapOf(SESSION_NAMED to "1"))
                renaming = null
            }
        }
        openInSpace?.let { id ->
            val space = spaceOf(id)
            OpenInSpaceSheet(space, open = { app -> openInSpace = null; startIn(app, id) },
                otherApps = { openInSpace = null; overlay = "search" }, dismiss = { openInSpace = null })
        }
        archivedFrom?.let { agent ->
            val put = remember(shell.windows, shell.jobs, state.projects, agent) {
                sessionsOf(shell, state.projects, archived = true).filter { it.window.ui["provider"] == agent }.sortedByDescending { it.updated }
            }
            ArchivedSheet(put, open = { archivedFrom = null; focus(it) }) { archivedFrom = null }
        }
        appsFrom?.let { session ->
            SessionAppsSheet(apps, { app -> appsFrom = null; openFromSession(app, session) }) { appsFrom = null }
        }
        pickerFor?.let { origin ->
            fun dismissPicker() {
                if (pickerFor === origin) pickerFor = null
            }
            fun takePicker(): Boolean {
                if (pickerFor !== origin) return false
                dismissPicker()
                if (origin.resolve(store.state.value) != null &&
                    model.state.value.projects.any { it.id == origin.project }) return true
                model.notice("The project window changed. Open the picker again.")
                return false
            }
            AgentPickerSheet(origin, shell, state.projects.nameOf(origin.project), model,
                dismiss = ::dismissPicker, beginSetup = ::takePicker,
                focus = { reviewed ->
                    synchronized(store) {
                        if (takePicker()) {
                            val target = origin.target(store.state.value, reviewed)
                            if (target == null) model.notice("Window changed. Choose it again.")
                            else manager.focus(target.id)
                        }
                    }
                },
                create = { agent ->
                    if (takePicker()) launch(WindowType.Agent, origin.project, agent.name, false)
                })
        }
    }
}

internal fun windowTitle(w: ShellWindow, state: WorkspaceUiState): String {
    // Multiple unscoped chats share a provider. Keep the exact picker name in window controls.
    if (w.ui.containsKey(LINUX_APP_ID) || w.isAssistantWindow) return w.displayTitle
    val folder = w.projectId?.takeIf { it != DRIVE_ID }?.let { state.projects.nameOf(it) }
    return when (w.type) {
        WindowType.Terminal -> listOfNotNull("Terminal", folder).joinToString(" — ")
        WindowType.Agent -> if (w.ui["provider"] == "Orion") "Orion Agent"
            else if (w.projectId == null) appFor(w).label
            else if (w.ui["provider"] == null && w.title.startsWith("Agents")) "Agents"
            else w.displayTitle.takeIf { it != w.title } ?: w.title.replace(" · ", " — ")
        WindowType.Files -> w.displayTitle.replaceFirst("Files · ", "Files — ")
        WindowType.Editor -> w.ui["document"]?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { doc ->
            listOfNotNull(doc, folder).joinToString(" — ")
        } ?: listOfNotNull("Editor", folder).joinToString(" — ")
        else -> w.displayTitle
    }
}

// ---------------------------------------------------------------------------------------------
// Desktop bars, widgets & icon grid




@Composable
internal fun AppGlyph(app: OsApp, size: Dp, contentDescription: String? = null) {
    val iconFile = app.iconFile
    val bitmap = if (app.id == ANDROID_BLENDER_APP) {
        val context = LocalContext.current.applicationContext
        var icon by remember(context) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(context) {
            icon = withContext(Dispatchers.IO) {
                runCatching { AndroidBlender.launcherIcon(context)?.toBitmap(180, 180)?.asImageBitmap() }.getOrNull()
            }
        }
        icon
    } else if (iconFile != null) {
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
    val shape = RoundedCornerShape(size * .26f)
    Box(
        Modifier.size(size)
            .background(Brush.verticalGradient(listOf(app.top, app.bottom)), shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(bitmap, contentDescription, Modifier
                .size(if (app.id == ANDROID_BLENDER_APP) size else size * .81f).clip(shape))
            app.drawable != null && app.ink == Color.Unspecified ->
                Image(painterResource(app.drawable), contentDescription, Modifier.size(size * app.glyphScale))
            app.drawable != null -> Icon(painterResource(app.drawable), contentDescription, Modifier.size(size * app.glyphScale), tint = app.ink)
            app.icon != null -> Icon(app.icon, contentDescription, Modifier.size(size * app.glyphScale), tint = app.ink)
            else -> Text(app.monogram.orEmpty(), style = OrionType.rowTitle.copy(fontSize = (size.value * .32f).sp, fontWeight = FontWeight.Bold),
                color = app.ink)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Windows & Chrome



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

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun BoxScope.WindowFrame(
    checkFrame: FrameCheck?,
    w: ShellWindow,
    shown: Boolean,
    parked: Boolean,
    interactive: Boolean,
    covering: Boolean,
    active: Boolean,
    area: DesktopArea,
    usableHeight: Float,
    compact: Boolean,
    stacked: Boolean,
    splitShare: Float,
    keyboardBounds: DesktopBounds?,
    title: String,
    job: ShellJob?,
    direction: Int,
    accent: Color,
    isSplit: Boolean,
    onSettled: (Boolean) -> Unit,
    onFocus: () -> Unit,
    onExpandPane: () -> Unit,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onMode: (String) -> Unit,
    onBounds: (Map<String, String>) -> Unit,
    onMenu: () -> Unit,
    content: @Composable () -> Unit,
) {
    val mode = w.desktopMode(compact)
    val density = LocalDensity.current.density
    var draft by remember(w.id) { mutableStateOf<DesktopBounds?>(null) }
    var resizingNow by remember(w.id) { mutableStateOf(false) }
    fun boundsFor(layout: String) = when (layout) {
        "max" -> DesktopBounds(0f, 0f, area.width, area.height)
        "left", "right" -> keyboardBounds ?: area.panePixels(stacked, layout == "left", splitShare, density).let {
            DesktopBounds(it.x / density, it.y / density, it.width / density, it.height / density)
        }
        else -> draft?.let(area::fit) ?: area.floating(w.ui)
    }
    val bounds = boundsFor(mode)
    val layout = updateTransition(mode, label = "Window layout")
    val animatedBounds by layout.animateValue(DesktopBoundsVector, transitionSpec = {
        if (initialState == targetState) snap() else OrionMotion.move()
    }, label = "Window bounds") { boundsFor(it) }
    val visibility = remember(w.id) { MutableTransitionState(false) }
    val settled by rememberUpdatedState(onSettled)
    val slide = remember { androidx.compose.animation.core.Animatable(0f) }
    val entering by rememberUpdatedState(direction)
    LaunchedEffect(shown, mode, covering, parked) {
        if (parked) {
            slide.animateTo(1f, OrionMotion.exit(130))
            return@LaunchedEffect
        }
        if (!shown && slide.value > 0f) {
            settled(false)
            return@LaunchedEffect
        }
        if (shown && slide.value > 0f) slide.animateTo(0f, OrionMotion.enter(190))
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
    val frameView = LocalView.current
    val placement = Modifier.absoluteOffset { IntOffset((bounds.x * density).roundToInt(), (bounds.y * density).roundToInt()) }
        .size(bounds.width.dp, bounds.height.dp)
        .then(if (parked) Modifier.clearAndSetSemantics {}
            .focusProperties { enter = { FocusRequester.Cancel } }.focusGroup() else Modifier)
        .then(if (checkFrame == null || draft != null || keyboardBounds != null ||
            when {
                checkFrame.split -> mode != "left" && mode != "right"
                checkFrame.maximized -> mode != "max"
                else -> mode != "float"
            }) Modifier else
            Modifier.onGloballyPositioned { coordinates ->
                val offset = coordinates.positionInParent()
                checkFrame.observe(w.id, WindowPixels(offset.x.roundToInt(), offset.y.roundToInt(),
                    coordinates.size.width, minOf(coordinates.size.height, (usableHeight * density).roundToInt())), checkFrame.space.onDisplay(frameView.desktopDisplay()))
            })
        .graphicsLayer {
            if (layout.isRunning && draft == null && bounds.width > 0 && bounds.height > 0) {
                val visual = animatedBounds
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = (visual.x - bounds.x) * density
                translationY = (visual.y - bounds.y) * density
                scaleX = visual.width / bounds.width
                scaleY = visual.height / bounds.height
            } else {
                // A parked window leaves the screen entirely; a returning one arrives from its tab's side.
                val away = slide.value
                val grow = if (entering == 2) 1f - .1f * away else 1f
                translationX = if (away >= 1f) size.width * 2f else if (entering == 1) away * size.width * .22f else 0f
                translationY = 0f
                scaleX = grow
                scaleY = grow
                alpha = 1f - away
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
        enter = when {
            !compact || mode != "max" -> fadeIn(OrionMotion.enter(140)) + scaleIn(OrionMotion.enter(200), initialScale = .94f)
            direction == 0 -> fadeIn(OrionMotion.enter(110))
            direction == 2 -> fadeIn(OrionMotion.enter(130)) + scaleIn(OrionMotion.enter(230), initialScale = .9f)
            else -> fadeIn(OrionMotion.enter(120)) + slideInHorizontally(OrionMotion.enter(220)) { it / 5 }
        },
        exit = when {
            !compact || mode != "max" -> fadeOut(OrionMotion.exit(120)) + scaleOut(OrionMotion.exit(150), targetScale = .94f)
            direction == 0 -> fadeOut(OrionMotion.exit(90))
            direction == 2 -> fadeOut(OrionMotion.exit(140)) + scaleOut(OrionMotion.exit(170), targetScale = .9f)
            else -> fadeOut(OrionMotion.exit(140)) + androidx.compose.animation.slideOutHorizontally(OrionMotion.exit(170)) { it / 5 }
        },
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
                val titleFill by animateColorAsState(if (active) OrionColors.surface1 else OrionColors.deskBg, OrionMotion.move(155), label = "Window focus")
                // Full-screen and split windows give their whole height to the work; the session bar and each header control them.
                if (isSplit && !floating) Spacer(Modifier.fillMaxWidth().height(2.dp)
                    .background(if (active) accent else OrionColors.surface2))
                if (floating) Row(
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
                if (!minimalTitle) Box(Modifier.padding(start = 6.dp)) { AppGlyph(appFor(w), 22.dp) }
                Text(
                    if (resizingNow) "${bounds.width.roundToInt()} × ${bounds.height.roundToInt()}" else title,
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    style = OrionType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (resizingNow) OrionColors.accentText else if (active) OrionColors.label else OrionColors.secondaryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (job != null && bounds.width >= 260f && (job.active || job.state == OrionJobState.Failed)) {
                    val (pillBg, pillInk, pillTxt) = when (job.state) {
                        OrionJobState.NeedsYou -> Triple(OrionColors.needsYou.copy(alpha = .2f), OrionColors.needsYouText, "Needs OK")
                        OrionJobState.Failed -> Triple(OrionColors.failed.copy(alpha = .2f), OrionColors.failedText, "Failed")
                        OrionJobState.Running -> Triple(OrionColors.accentTint, OrionColors.accentText, "Working")
                        else -> Triple(OrionColors.surface3, OrionColors.secondaryLabel, job.state.label)
                    }
                    Box(Modifier.clip(OrionShapes.pill).background(pillBg).padding(horizontal = 8.dp, vertical = 3.dp)) {
                        if (bounds.width < 420f) {
                            Box(Modifier.size(9.dp).background(pillInk, CircleShape).semantics { contentDescription = pillTxt })
                        } else Text(pillTxt, style = OrionType.rowTitle.copy(fontSize = 11.sp),
                            color = pillInk, maxLines = 1, softWrap = false)
                    }
                }
                WindowActionButton(OrionIcons.More, "Window menu for $title", onMenu)
                if (bounds.width >= 260f) WindowActionButton(OrionIcons.ChevronDown, "Minimise $title", onMinimize)
                if (bounds.width >= 340f) WindowActionButton(OrionIcons.OpenWindow, "Full screen") { onMode("max") }
                if (!minimalTitle) WindowActionButton(OrionIcons.Xmark, "Close $title", onClose)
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
private fun WindowActionButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp, 44.dp).clip(OrionShapes.control)
        .clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(17.dp), tint = OrionColors.secondaryLabel)
    }
}

internal fun windowShort(w: ShellWindow): String = w.title.takeIf {
    w.ui.containsKey(LINUX_APP_ID) || w.isAssistantWindow
} ?: when (w.type) {
    WindowType.Agent -> w.displayTitle.takeIf { it != w.title || w.ui[SESSION_NAMED] == "1" } ?: w.title.substringAfter(" · ", appFor(w).label)
    WindowType.Terminal -> "Terminal"
    WindowType.Editor -> w.ui["document"]?.substringAfterLast('/')?.ifBlank { "Editor" } ?: "Editor"
    WindowType.Preview -> if (DEMO_DIGEST in w.ui && w.title == "Orbit preview")
        w.projectId?.take(6) ?: w.title else w.displayTitle.substringAfter(" · ")
    else -> w.displayTitle.substringAfter(" · ")
}





// ---------------------------------------------------------------------------------------------
// Control Center & Toggles

private class Toggles(val context: Context) {
    var torch by mutableStateOf(false)
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val camera = context.getSystemService(CameraManager::class.java)
    private val torchId = runCatching {
        camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == torchId) torch = enabled }
    }

    @Suppress("DEPRECATION")
    fun toggleWifi(wifi: Boolean) {
        val ok = runCatching { wifiManager.setWifiEnabled(!wifi) }.getOrDefault(false)
        if (!ok) open(Settings.ACTION_WIFI_SETTINGS)
    }

    @Suppress("DEPRECATION", "MissingPermission")
    fun toggleBluetooth(bluetooth: Boolean) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val ok = runCatching { if (bluetooth) adapter.disable() else adapter.enable() }.getOrDefault(false)
        if (!ok) open(Settings.ACTION_BLUETOOTH_SETTINGS)
    }

    fun toggleTorch() {
        val id = torchId ?: return
        runCatching { camera.setTorchMode(id, !torch) }
    }

    val hasTorch get() = torchId != null

    fun open(action: String) {
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun start() { runCatching { camera.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper())) } }
    fun stop() { runCatching { camera.unregisterTorchCallback(torchCallback) } }
}

@Composable
private fun rememberToggles(): Toggles {
    val context = LocalContext.current
    val toggles = remember { Toggles(context) }
    DisposableEffect(toggles) { toggles.start(); onDispose { toggles.stop() } }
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
    val controls = rememberToggles()
    val reading by LocalDesktopReadings.current.status.collectAsStateWithLifecycle()
    val t = reading ?: DesktopStatus()
    val running = shell.jobs.count { it.active }
    val needs = shell.needsYouCount
    OrionSheet("Control Center", dismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(OrionColors.surface2).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CcToggle(OrionIcons.Wifi, "Wi-Fi", if (reading == null) "..." else if (t.wifi) "On" else "Off",
                    t.wifi, enabled = reading != null) { controls.toggleWifi(t.wifi) }
                CcToggle(OrionIcons.Bluetooth, "Bluetooth", if (reading == null) "..." else if (t.bluetooth) "On" else "Off",
                    t.bluetooth, enabled = reading != null) { controls.toggleBluetooth(t.bluetooth) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CcTile(OrionIcons.Flashlight, "Flashlight", controls.torch, enabled = controls.hasTorch, onClick = controls::toggleTorch)
                CcTile(OrionIcons.Moon, "Keep awake", shell.keepCpuAwake) { store.setKeepCpuAwake(!shell.keepCpuAwake) }
            }
        }
        Spacer(Modifier.height(10.dp))
        SectionHeader("Display & Mirroring")
        Spacer(Modifier.height(6.dp))
        MonitorRows(Modifier.padding(bottom = 8.dp), OrionColors.surface2) { dismiss() }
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
private fun CcToggle(icon: ImageVector, label: String, value: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Switch, onClick = onClick)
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
        .background(if (on) OrionColors.accent else OrionColors.surface2).clickable(enabled = enabled, role = Role.Switch, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$label, ${if (on) "on" else "off"}" }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (on) Color.Black else if (enabled) Color.White else Color.White.copy(alpha = .3f))
        Text(label, style = OrionType.rowTitle.copy(fontSize = 13.sp), color = if (on) Color.Black else Color.White, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Spotlight Search


/** For Files: the folder project id for a Files window's current directory. */
internal fun folderIdFor(projectId: String?, directory: String): String? = when {
    projectId == DRIVE_ID -> if (directory.isEmpty()) DRIVE_ID else FOLDER_PREFIX + directory
    projectId?.startsWith(FOLDER_PREFIX) == true -> FOLDER_PREFIX + listOf(projectId.removePrefix(FOLDER_PREFIX), directory)
        .filter(String::isNotEmpty).joinToString("/")
    else -> projectId
}

/** Hands children one stable object whose callbacks always reach the newest state, so they can skip recomposition. */
@Composable
private fun <T> rememberLatest(value: T, wrap: (() -> T) -> T): T {
    val latest = rememberUpdatedState(value)
    return remember { wrap { latest.value } }
}

