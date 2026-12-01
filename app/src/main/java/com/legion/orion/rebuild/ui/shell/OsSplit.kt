package com.legion.orion.rebuild.ui.shell

import android.content.res.Configuration
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellJob
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlin.math.roundToInt

@Composable
internal fun OsSplit(
    pair: List<ShellWindow>, activeId: String, savedFraction: Float, projects: List<Project>,
    jobFor: (ShellWindow) -> ShellJob?, focus: (String) -> Unit, resize: (Float) -> Unit,
    expand: (ShellWindow) -> Unit, options: (ShellWindow) -> Unit, captureArea: (Rect) -> Unit,
    content: @Composable (ShellWindow) -> Unit,
) {
    val config = LocalConfiguration.current
    val sideBySide = config.orientation == Configuration.ORIENTATION_LANDSCAPE || config.screenWidthDp >= 840
    val grip = 20.dp
    var fraction by remember(pair[0].id, pair[1].id, savedFraction) {
        mutableFloatStateOf(savedFraction.takeIf { it.isFinite() }?.coerceIn(.25f, .75f) ?: .5f)
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        val span = with(LocalDensity.current) { ((if (sideBySide) maxWidth else maxHeight) - grip).toPx().coerceAtLeast(1f) }
        val drag = rememberDraggableState { delta -> fraction = (fraction + delta / span).coerceIn(.25f, .75f) }
        val divider: @Composable () -> Unit = {
            Box((if (sideBySide) Modifier.width(grip).fillMaxHeight() else Modifier.height(grip).fillMaxWidth())
                .draggable(drag, if (sideBySide) Orientation.Horizontal else Orientation.Vertical,
                    onDragStopped = { resize(fraction) })
                .semantics {
                    contentDescription = "Resize split"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, .25f.. .75f)
                    setProgress {
                        fraction = it.coerceIn(.25f, .75f)
                        resize(fraction)
                        true
                    }
                    customActions = listOf(CustomAccessibilityAction("Equal panes") { fraction = .5f; resize(.5f); true })
                }, contentAlignment = Alignment.Center) {
                Spacer((if (sideBySide) Modifier.size(5.dp, 44.dp) else Modifier.size(44.dp, 5.dp))
                    .background(Color(0xff636366), RoundedCornerShape(3.dp)))
            }
        }
        val pane: @Composable (Int, Modifier) -> Unit = { i, modifier ->
            val window = pair[i]
            key(window.id) {
                SplitPane(window, projects.firstOrNull { it.id == window.projectId }?.name, jobFor(window),
                    window.id == activeId, modifier, { focus(window.id) }, { expand(window) }, { options(window) },
                    captureArea) { content(window) }
            }
        }
        if (sideBySide) Row(Modifier.fillMaxSize()) {
            pane(0, Modifier.weight(fraction)); divider(); pane(1, Modifier.weight(1f - fraction))
        } else Column(Modifier.fillMaxSize()) {
            pane(0, Modifier.weight(fraction)); divider(); pane(1, Modifier.weight(1f - fraction))
        }
    }
}

@Composable
private fun SplitPane(
    window: ShellWindow, projectName: String?, job: ShellJob?, active: Boolean, modifier: Modifier,
    focus: () -> Unit, expand: () -> Unit, options: () -> Unit, captureArea: (Rect) -> Unit,
    content: @Composable () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val activeNow by rememberUpdatedState(active)
    val focusNow by rememberUpdatedState(focus)
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.fillMaxSize().clip(shape).background(OrionColors.surface1)
        .then(if (active) Modifier.border(1.dp, OrionColors.accent.copy(alpha = .4f), shape) else Modifier)
        .semantics { paneTitle = window.displayTitle }
        .pointerInput(window.id) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!activeNow) { focusManager.clearFocus(); focusNow() }
            }
        }.onFocusChanged { if (it.hasFocus && !activeNow) focusNow() }.focusGroup()) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(OrionColors.surface2, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center) {
                Icon(window.type.icon(), null, Modifier.size(15.dp), tint = OrionColors.label)
            }
            ShellText(listOfNotNull(window.displayTitle, projectName).joinToString(" · "), Modifier.weight(1f),
                size = 14, bold = true, color = OrionColors.label)
            if (job?.active == true) StatusGlyph(job.state, size = 16.dp)
            Box {
                ShellIcon(OrionIcons.More, "Options for ${window.displayTitle}", { menu = true })
                if (menu) OrionContextMenu(listOf(
                    OrionMenuAction("Full screen", expand, OrionIcons.OpenWindow),
                    OrionMenuAction("Window actions", options, OrionIcons.More),
                ), { menu = false })
            }
        }
        Box(Modifier.fillMaxSize().onGloballyPositioned {
            if (active) {
                val r = it.boundsInWindow()
                captureArea(Rect(r.left.roundToInt(), r.top.roundToInt(), r.right.roundToInt(), r.bottom.roundToInt()))
            }
        }) { content() }
    }
}
