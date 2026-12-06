package com.legion.orion.rebuild.ui.theme

import android.animation.ValueAnimator
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

@Composable
fun OrionSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    headerGap: Dp = 10.dp,
    showTitle: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var closing by remember { mutableStateOf(false) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val visibility = remember { Animatable(0f) }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(closing) {
        visibility.animateTo(if (closing) 0f else 1f, if (closing) OrionMotion.exit(190) else OrionMotion.enter(245))
        if (closing) latestDismiss()
    }
    Dialog(
        onDismissRequest = { closing = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            window?.setDimAmount(0f) // The scrim below owns the dim amount.
            window?.setWindowAnimations(0)
            // Keep the dialog in place while Compose lays out the sheet within the IME insets.
            @Suppress("DEPRECATION")
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        var height by remember { mutableIntStateOf(0) }
        var drag by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        val dragDisplay by animateFloatAsState(drag, if (dragging) snap() else tween(220), label = "Sheet drag")
        val velocityThreshold = with(LocalDensity.current) { 800.dp.toPx() }
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        val sheetFocus = remember { FocusRequester() }
        FocusOnWindowOpen(sheetFocus)
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                closing = true
                true
            } else false
        }) {
            Spacer(Modifier.fillMaxSize()
                .graphicsLayer { alpha = visibility.value }
                .background(Color.Black.copy(alpha = .45f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { closing = true }
                .semantics { contentDescription = "Dismiss $title" })
            Column(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                    .widthIn(max = 720.dp).then(modifier).fillMaxWidth()
                    .onSizeChanged { height = it.height }
                    .graphicsLayer {
                        val fraction = visibility.value
                        translationY = if (reducedMotion) dragDisplay else size.height * (1f - fraction) + dragDisplay * fraction
                        alpha = if (reducedMotion) fraction else 1f
                    }.clip(shape).background(OrionColors.surface1)
                    .semantics {
                        paneTitle = title
                        dismiss { closing = true; true }
                    }
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta -> drag = (drag + delta).coerceIn(0f, height.toFloat()) },
                        enabled = !closing,
                        onDragStarted = { dragging = true },
                        onDragStopped = { velocity ->
                            dragging = false
                            if (drag >= height / 3f || velocity > velocityThreshold) closing = true else drag = 0f
                        },
                    )
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            ) {
                Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 10.dp)
                    .then(if (showTitle) Modifier else Modifier.focusRequester(sheetFocus).focusable())
                    .size(36.dp, 5.dp).background(OrionColors.surface4, RoundedCornerShape(3.dp)))
                if (showTitle) Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = headerGap),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(title, Modifier.weight(1f).focusRequester(sheetFocus).focusable().semantics { heading() },
                        style = OrionType.sheetTitle, color = OrionColors.label)
                    if (subtitle != null) {
                        Text(subtitle, style = OrionType.secondary, color = OrionColors.secondaryLabel)
                    }
                }
                content()
            }
        }
    }
}

data class OrionMenuAction(
    val label: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val subtitle: String? = null,
    val shortcut: String? = null,
    val destructive: Boolean = false,
    val dividerAfter: Boolean = false,
)

private object MenuPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val y = if (anchorBounds.bottom + popupContentSize.height <= windowSize.height) {
            anchorBounds.bottom
        } else {
            anchorBounds.top - popupContentSize.height
        }
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

/** A popup or dialog can compose before Android has given its window keyboard focus. */
@Composable
private fun FocusOnWindowOpen(target: FocusRequester) {
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(target, windowFocused) {
        if (windowFocused) target.requestFocus()
    }
}

/** Put the visible menu and its trigger in the same Box to anchor the popup to the trigger. */
@Composable
fun OrionContextMenu(
    actions: List<OrionMenuAction>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (actions.isEmpty()) return
    val shape = RoundedCornerShape(if (compact) 10.dp else 16.dp)
    val motion = rememberOverlayMotion(onDismiss)
    Popup(popupPositionProvider = MenuPosition, onDismissRequest = { motion.dismiss() }, properties = PopupProperties(focusable = true)) {
        val focusManager = LocalFocusManager.current
        val firstItem = remember { FocusRequester() }
        val surface = if (compact) OrionColors.surface3.copy(alpha = .97f) else OrionColors.surface2.copy(alpha = .96f)
        Column(
            modifier.width(if (compact) 262.dp else 300.dp).graphicsLayer {
                alpha = motion.progress.value
                translationY = -5.dp.toPx() * (1f - alpha)
                scaleX = .985f + alpha * .015f
                scaleY = scaleX
            }.clip(shape)
                .background(surface)
                .then(if (compact) Modifier.border(.5.dp, Color.White.copy(alpha = .1f), shape).padding(5.dp) else Modifier)
                .verticalScroll(rememberScrollState())
                .semantics { paneTitle = "Actions" }
                .onPreviewKeyEvent { event ->
                    if (motion.closing) return@onPreviewKeyEvent true
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> { motion.dismiss(); true }
                        Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Next)
                        Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Previous)
                        else -> false
                    }
                },
        ) {
            actions.forEachIndexed { index, action ->
                val interaction = remember { MutableInteractionSource() }
                val focus by interaction.collectIsFocusedAsState()
                val hover by interaction.collectIsHoveredAsState()
                val focusedWithKeyboard = focus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
                val active = focus && compact || hover || focusedWithKeyboard
                val highlighted = compact && active
                val color = if (action.destructive && !highlighted) OrionColors.failed else OrionColors.label
                val divider = when {
                    compact || index == actions.lastIndex -> 0.dp
                    action.dividerAfter -> 8.dp
                    else -> .5.dp
                }
                val dividerColor = if (action.dividerAfter) Color.Black.copy(alpha = .35f) else OrionColors.separator
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = if (compact) 28.dp else if (action.destructive && action.subtitle != null) 56.dp else 46.dp)
                        .then(if (index == 0) Modifier.focusRequester(firstItem) else Modifier)
                        // Clickable normally excludes touch-mode focus, including a menu opened by tap.
                        .focusProperties { canFocus = true }
                        .then(if (compact) Modifier.clip(RoundedCornerShape(6.dp)) else Modifier)
                        .background(when {
                            highlighted -> OrionColors.accent
                            active -> OrionColors.surface3
                            else -> Color.Transparent
                        })
                        .drawBehind {
                            if (divider.value > 0) {
                                val thickness = divider.toPx()
                                drawRect(dividerColor, Offset(0f, size.height - thickness), Size(size.width, thickness))
                            }
                        }
                        .clickable(interactionSource = interaction, indication = null, enabled = !motion.closing, role = Role.Button) {
                            motion.dismiss(action.onClick)
                        }
                        .padding(bottom = divider)
                        .padding(horizontal = if (compact) 10.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(action.label, style = OrionType.body.copy(fontSize = if (compact) 13.sp else 16.sp), color = color)
                        if (action.subtitle != null) {
                            Text(action.subtitle, style = OrionType.secondary.copy(fontSize = 12.sp),
                                color = if (action.destructive) OrionColors.failedText.copy(alpha = .85f) else OrionColors.secondaryLabel)
                        }
                    }
                    if (compact && action.shortcut != null) {
                        Text(action.shortcut, style = OrionType.secondary.copy(fontSize = 11.5.sp),
                            color = if (highlighted) OrionColors.label else OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else if (action.icon != null) {
                        Icon(action.icon, contentDescription = null, Modifier.size(18.dp), tint = color)
                    }
                }
                if (compact && action.dividerAfter && index < actions.lastIndex) {
                    Spacer(Modifier.padding(vertical = 4.dp, horizontal = 6.dp)
                        .fillMaxWidth().height(.5.dp).background(Color.White.copy(alpha = .12f)))
                }
            }
            FocusOnWindowOpen(firstItem)
        }
    }
}
