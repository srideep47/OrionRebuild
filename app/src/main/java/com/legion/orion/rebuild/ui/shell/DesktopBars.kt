package com.legion.orion.rebuild.ui.shell

import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.animation.core.animate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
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
import androidx.compose.animation.core.animateFloatAsState

/*
 * The desktop around the windows: icons, widgets, the taskbar that waits at an edge and the dock on large screens.
 */

private val pinned = listOf("files", "terminal", "editor", "Claude", "Codex", "browser")

/** One quiet line on large screens: where you are, and what needs you. Everything else is in the dock. */
@Composable
internal fun DeskTopMenuBar(shell: ShellState, activeTitle: String, onSearch: () -> Unit, onActivity: () -> Unit) {
    var clock by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            kotlinx.coroutines.delay(15_000)
        }
    }
    val battery = LocalDesktopReadings.current.status.collectAsStateWithLifecycle().value?.battery ?: -1
    val attention = shell.attention.size
    // One bar together with Android's status bar, which already shows the time and the battery when it is there.
    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val statusBar = edges.getTop(LocalDensity.current) > 0
    Box(Modifier.fillMaxWidth().height(34.dp).drawBehind {
        val left = edges.getLeft(this, layoutDirection).toFloat()
        val top = edges.getTop(this).toFloat()
        drawRect(OrionColors.glassSolid, Offset(-left, -top),
            androidx.compose.ui.geometry.Size(size.width + left + edges.getRight(this, layoutDirection), size.height + top))
    }) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AssistantOrb(16)
            Text("Orion", style = OrionType.rowTitle.copy(fontSize = 13.sp), maxLines = 1, softWrap = false)
            Text(activeTitle, Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (attention > 0) Text("$attention need" + (if (attention == 1) "s" else "") + " you", Modifier.clip(OrionShapes.pill)
                .clickable(role = Role.Button, onClick = onActivity).padding(horizontal = 8.dp, vertical = 5.dp),
                style = OrionType.rowTitle.copy(fontSize = 12.sp), color = OrionColors.needsYouText, maxLines = 1, softWrap = false)
            Box(Modifier.size(34.dp).clickable(role = Role.Button, onClick = onSearch), contentAlignment = Alignment.Center) {
                Icon(OrionIcons.Search, "Search", Modifier.size(16.dp), tint = OrionColors.label)
            }
            if (battery >= 0 && !statusBar) Text("$battery%", style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1, softWrap = false)
            if (!statusBar) Text(clock, style = OrionType.rowTitle.copy(fontSize = 12.5.sp), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
internal fun DeskWidgetsRail(
    shell: ShellState,
    state: WorkspaceUiState,
    prefs: DesktopPrefs,
    modifier: Modifier,
    onOpenActivity: () -> Unit,
) {
    val telemetry by LocalDesktopReadings.current.resources.collectAsStateWithLifecycle()
    val agents = shell.jobs.filter { it.kind == JobKind.Agent && it.active }
    val builds = shell.jobs.filter { (it.kind == JobKind.Build || it.kind == JobKind.Server) && (it.active || it.state == OrionJobState.Failed) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (agents.isNotEmpty()) ListCard(color = OrionColors.surface1.copy(alpha = .86f)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("AGENTS · ${agents.size}", style = OrionType.section)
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
                Text("${telemetry?.usedRamGb ?: "..."} / ${telemetry?.totalRamGb ?: "..."} RAM", style = OrionType.rowTitle.copy(fontSize = 13.sp))
                Text("${telemetry?.cores ?: "..."} cores · ${telemetry?.freeStorageGb ?: "..."} free", style = OrionType.secondary.copy(fontSize = 12.sp))
                Text(state.setup + (telemetry?.thermalLabel?.let { " · $it" }.orEmpty()),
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
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DesktopIcons(
    area: DesktopArea,
    shell: ShellState,
    apps: List<OsApp>,
    grouped: Boolean,
    shortScreen: Boolean,
    bar: @Composable (Modifier) -> Unit,
    typing: Boolean,
    resume: (ShellWindow) -> Unit,
    allWindows: () -> Unit,
    search: () -> Unit,
    another: (OsApp) -> Unit,
    open: (String) -> Unit,
    restart: (ShellJob) -> Unit,
    review: () -> Unit,
    dismissAll: () -> Unit,
    plan: AssistantPlan?,
    planWorking: Boolean,
    carryOn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lost = shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen }
    val safeRestart = remember(lost) { lost.filter { it.restartable }.primaryBeforeTabs() }
    val layout = remember(apps, grouped) { launcherLayout(apps, grouped) }
    val icon = when {
        grouped -> (area.height / 14f).coerceIn(42f, 54f).dp
        shortScreen -> 46.dp
        else -> area.iconSize.dp
    }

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
        // A working agent shows a calm blue count unless something is more urgent.
        shell.jobs.filter { it.kind == JobKind.Agent && it.state == OrionJobState.Running && !it.isOpenEndedSession }
            .groupBy { job -> shell.windows.firstOrNull { it.id == job.windowId }?.appId() ?: job.details["provider"] }
            .forEach { (id, jobs) -> if (id != null && id !in out) out[id] = OrionColors.accentFill to jobs.size }
        val att = shell.attention.size
        if (att > 0) out["activity"] = OrionColors.needsYou to att
        out
    }

    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val cells = when {
        grouped -> GridCells.Fixed(((area.width - 20) / (76f * fontScale)).toInt().coerceIn(2, 4))
        shortScreen -> GridCells.Adaptive((82f * fontScale).dp)
        else -> GridCells.Adaptive(icon + (22f + (area.width / 80f).coerceAtMost(12f)).dp)
    }
    val dim = animateFloatAsState(if (typing) .3f else 1f, OrionMotion.enter(180), label = "Home while typing")
    var dockHeight by remember { mutableIntStateOf(0) }
    val ime = WindowInsets.ime
    val edges = WindowInsets.systemBars
    // Pulling the icons down opens search, like on a phone's own home screen.
    val searchNow by rememberUpdatedState(search)
    val pullLimit = with(LocalDensity.current) { 64.dp.toPx() }
    val pull = remember(pullLimit) { PullToSearch(pullLimit) { searchNow() } }
    val windowsOf = { app: OsApp -> shell.windows.filter { it.open && it.appId() == app.id && it.type != WindowType.AgentApp } }
    Column(modifier) {
        LazyVerticalGrid(
            cells, Modifier.fillMaxWidth().weight(1f).nestedScroll(pull).graphicsLayer { alpha = dim.value; translationY = pull.offset * .4f },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (grouped) 5.dp else 12.dp),
        ) {
            if (lost.isNotEmpty()) item(key = "interrupted", span = { GridItemSpan(maxLineSpan) }) {
                var expanded by rememberSaveable { mutableStateOf(false) }
                Column(Modifier.padding(horizontal = 8.dp).widthIn(max = 850.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xFF1C2434))
                    .border(1.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(18.dp))) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(OrionIcons.Activity, null, Modifier.size(21.dp), tint = OrionColors.needsYouText)
                        Column(Modifier.weight(1f)) {
                            Text(if (lost.size == 1) "1 interrupted job" else lost.size.toString() + " interrupted jobs",
                                style = OrionType.rowTitle, maxLines = 2)
                            Text("Stopped when Orion closed", style = OrionType.secondary.copy(fontSize = 11.sp))
                        }
                        PillButton("Review", review, style = PillStyle.Tinted)
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { expanded = !expanded },
                            contentAlignment = Alignment.Center) {
                            Icon(OrionIcons.More, "Recovery options", Modifier.size(19.dp), tint = OrionColors.label)
                        }
                    }
                    if (expanded) {
                        FlowRow(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (safeRestart.isNotEmpty()) {
                                PillButton("Restart " + safeRestart.size, { expanded = false; safeRestart.forEach(restart) }, style = PillStyle.Primary)
                            }
                            PillButton("Dismiss", { expanded = false; dismissAll() })
                        }
                    }
                }
            }
            if (!shortScreen && plan != null && !plan.finished) item(key = "plan", span = { GridItemSpan(maxLineSpan) }) {
                PlanCard(plan, planWorking, carryOn, null, Modifier.padding(horizontal = 8.dp).widthIn(max = 850.dp))
            }
            if (!shortScreen && shell.windows.any { it.open && it.ui["min"] == "1" && it.type != WindowType.AgentApp }) {
                item(key = "resume-windows", span = { GridItemSpan(maxLineSpan) }) { ResumeWindows(shell, resume, allWindows) }
            }
            layout.sections.forEachIndexed { index, section ->
                if (section.title.isNotEmpty()) item(key = "heading:$index", span = { GridItemSpan(maxLineSpan) }) {
                    val custom = layout.customAgent?.takeIf { index == 0 }
                    HomeSectionTitle(section.title, custom, badgeMap[custom?.id], open)
                }
                items(section.apps, key = { it.id }) { app ->
                    LauncherTile(app, icon, badgeMap[app.id], open, windowsOf, resume, another,
                        Modifier.animateItem(OrionMotion.enter(160), OrionMotion.move(), OrionMotion.exit(120)))
                }
            }
        }
        // The bar rides on the keyboard while the icons and the dock stay where they are.
        if (!shortScreen) bar(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 620.dp).fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp).graphicsLayer {
                translationY = -(ime.getBottom(this) - edges.getBottom(this) - dockHeight).coerceAtLeast(0).toFloat()
            })
        if (grouped) HomeDock(layout.dock, badgeMap, open, windowsOf, resume, another, allWindows, Modifier.onSizeChanged { dockHeight = it.height })
    }
}

private enum class Edge { Left, Right, Top, Bottom }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.EdgeBar(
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
            val windows = remember(shell.windows) { shell.windows.filter { it.open } }
            val running = remember(windows) { windows.mapTo(mutableSetOf()) { it.appId() } }
            val shortScreen = maxHeight < 480.dp
            val iconSize = if (shortScreen) 36.dp else if (compact) 42.dp else 48.dp
            val topSection: @Composable () -> Unit = {
                BarLabeledPill(
                    label = if (windows.isEmpty()) "Windows" else "Windows (${windows.size})",
                    description = "All ${windows.size} windows",
                    tinted = true,
                ) { onSwitcher("All") }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarButton(OrionIcons.Monitor, "Show desktop", onDesktop)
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
                            ), { menu = false })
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
                                ), { menu = false })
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
internal fun BoxScope.DeskPinnedDock(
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
            BarButton(OrionIcons.Monitor, "Show desktop", onDesktop)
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
                    val single = members.singleOrNull()
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        if (single != null) {
                            BarApp(appFor(single), windowShort(single), dockIcon, running = true, focused = focused,
                                onClick = { onWindow(members) }, onHold = { menu = true })
                        } else {
                            BarGroup(members, dockIcon, focused, onClick = { onWindow(members) }, onHold = { menu = true })
                        }
                        if (menu) OrionContextMenu(listOfNotNull(
                            OrionMenuAction(if (single != null) windowShort(single) else "Show split", { menu = false; onWindow(members) }, OrionIcons.OpenWindow),
                            single?.let { OrionMenuAction("New window", { menu = false; onApp(it.appId()) }, OrionIcons.Add) },
                            OrionMenuAction(if (single != null) "Close window" else "Close split pair", { menu = false; onClose(members) }, OrionIcons.CloseWindow, destructive = true),
                        ), { menu = false })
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
            BarButton(OrionIcons.ChevronDown, "Hide the dock") { prefs.updateDockPinned(false) }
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
    val demo = members.firstOrNull { DEMO_DIGEST in it.ui }
    val label = demo?.let { windowShort(it).removePrefix("Orbit ") }
        ?: members.take(2).joinToString(" + ") { windowShort(it) }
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
        Text(label, Modifier.padding(horizontal = 4.dp),
            style = OrionType.body.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
            color = Color.White.copy(alpha = .9f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Box(Modifier.size(4.dp).background(Color.White.copy(alpha = .85f), CircleShape))
    }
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
    val toggles = LocalDesktopReadings.current.status.collectAsStateWithLifecycle().value ?: DesktopStatus()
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

/** Counts how far the resting icons are pulled down. Past [limit], letting go opens search. */
private class PullToSearch(private val limit: Float, private val open: () -> Unit) : NestedScrollConnection {
    var offset by mutableFloatStateOf(0f)
        private set
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (offset <= 0f || available.y >= 0f) return Offset.Zero
        val used = maxOf(available.y, -offset)
        offset += used
        return Offset(0f, used)
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        offset = (offset + available.y).coerceAtMost(limit * 2)
        return Offset(0f, available.y)
    }
    override suspend fun onPreFling(available: Velocity): Velocity {
        if (offset <= 0f) return Velocity.Zero
        if (offset >= limit) open()
        animate(offset, 0f, animationSpec = OrionMotion.exit(160)) { value, _ -> offset = value }
        return available
    }
}
