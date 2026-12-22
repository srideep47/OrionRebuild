package com.legion.orion.rebuild.ui.theme

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import com.legion.orion.rebuild.ui.shell.LocalLiveControls
import com.legion.orion.rebuild.ui.shell.LiveSheetBar
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.ui.text.font.FontWeight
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

/** A sheet has its own window, which Android keeps clear of the status bar. The main screen dims the rest. */
internal class SheetEdge(val shown: () -> Float) {
    /** The sheet itself, in the same window, so its colour can go on down to the edge of the screen. */
    var sheet by mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)
    var covered by mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)
    companion object { val open = androidx.compose.runtime.mutableStateListOf<SheetEdge>() }
}

internal fun Modifier.dimSheetEdges(): Modifier = drawWithContent {
    drawContent()
    SheetEdge.open.forEach { edge ->
        val inside = edge.covered
        val dim = .45f * edge.shown()
        if (!inside.isEmpty && dim > 0f) {
            fun strip(left: Float, top: Float, right: Float, bottom: Float) {
                if (right > left && bottom > top) drawRect(Color.Black, androidx.compose.ui.geometry.Offset(left, top),
                    androidx.compose.ui.geometry.Size(right - left, bottom - top), alpha = dim)
            }
            strip(0f, 0f, size.width, inside.top)
            strip(0f, inside.bottom, size.width, size.height)
            // Nothing may show between the bottom of a settled sheet and the bottom of the screen.
            val settled = ((edge.shown() - .85f) / .15f).coerceIn(0f, 1f)
            if (settled > 0f && inside.bottom < size.height && edge.sheet.bottom >= inside.height - 1f)
                drawRect(OrionColors.surface1, androidx.compose.ui.geometry.Offset(inside.left + edge.sheet.left, inside.bottom),
                    androidx.compose.ui.geometry.Size(edge.sheet.width, size.height - inside.bottom), alpha = settled)
            strip(0f, inside.top, inside.left, inside.bottom)
            strip(inside.right, inside.top, size.width, inside.bottom)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun OrionSheet(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    headerGap: Dp = 10.dp,
    showTitle: Boolean = true,
    focusHeader: Boolean = true,
    onDismissStart: (() -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
    fullScreen: Boolean = false,
    backdrop: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var closing by remember { mutableStateOf(false) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val startDismiss by rememberUpdatedState(onDismissStart)
    fun beginDismiss() {
        if (closing) return
        closing = true
        startDismiss?.invoke()
    }
    val ownerView = LocalView.current
    val ownerKeyboard = WindowInsets.ime
    val visibility = remember { Animatable(0f) }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(closing) {
        visibility.animateTo(if (closing) 0f else 1f, if (closing) OrionMotion.exit(190) else OrionMotion.enter(245))
        if (closing) latestDismiss()
    }
    val edge = remember { SheetEdge { visibility.value } }
    androidx.compose.runtime.DisposableEffect(edge) {
        SheetEdge.open += edge
        onDispose { SheetEdge.open -= edge }
    }
    Dialog(
        onDismissRequest = { onNavigateBack?.invoke() ?: beginDismiss() },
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
        val shape = OrionShapes.sheet
        val sheetFocus = remember { FocusRequester() }
        val controls = LocalLiveControls.current?.current
        val muteFocus = remember { FocusRequester() }
        val inputMode = LocalInputModeManager.current
        // Dispatch Escape at the dialog window so it works even without a focused child.
        val latestBack by rememberUpdatedState(onNavigateBack)
        if (window != null && onNavigateBack != null) {
            androidx.compose.runtime.DisposableEffect(window) {
                val original = window.callback
                val callback = object : android.view.Window.Callback by original {
                    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                        if (event.keyCode != android.view.KeyEvent.KEYCODE_ESCAPE) return original.dispatchKeyEvent(event)
                        val back = latestBack ?: return original.dispatchKeyEvent(event)
                        if (event.action == android.view.KeyEvent.ACTION_UP && !event.isCanceled) back()
                        return true
                    }
                }
                window.callback = callback
                onDispose { if (window.callback === callback) window.callback = original }
            }
        }
        // The live shortcut also works when touch left the sheet without a focused child.
        if (controls?.live == true && window != null) {
            androidx.compose.runtime.DisposableEffect(window, inputMode) {
                val root = window.decorView
                val fallback = android.view.View.OnUnhandledKeyEventListener { _, event ->
                    if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                        event.keyCode == android.view.KeyEvent.KEYCODE_L &&
                        event.hasModifiers(android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON)) {
                        inputMode.requestInputMode(InputMode.Keyboard)
                        muteFocus.requestFocus()
                        true
                    } else false
                }
                root.addOnUnhandledKeyEventListener(fallback)
                onDispose { root.removeOnUnhandledKeyEventListener(fallback) }
            }
        }
        if (focusHeader) FocusOnWindowOpen(sheetFocus)
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (controls?.live == true && it.type == KeyEventType.KeyDown && it.key == Key.L &&
                it.isCtrlPressed && it.isShiftPressed && !it.isAltPressed && !it.isMetaPressed) {
                inputMode.requestInputMode(InputMode.Keyboard)
                muteFocus.requestFocus()
                true
            } else if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                onNavigateBack?.invoke() ?: beginDismiss()
                true
            } else false
        }) {
            Spacer(Modifier.fillMaxSize()
                .graphicsLayer { alpha = visibility.value }
                .background(Color.Black.copy(alpha = .45f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { beginDismiss() }
                .semantics { contentDescription = "Dismiss $title" })
            // Dialog content has its own window. Parent imePadding may already have consumed
            // the activity insets, so apply the dialog's raw safe area exactly once.
            val dialogView = LocalView.current
            val density = LocalDensity.current
            var overlap by remember { mutableIntStateOf(0) }
            androidx.compose.runtime.DisposableEffect(ownerView, dialogView) {
                val frame = android.graphics.Rect()
                val location = IntArray(2)
                val observer = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    ownerView.getWindowVisibleDisplayFrame(frame)
                    ownerView.rootView.getLocationOnScreen(location)
                    val (rootX, rootY) = location
                    dialogView.getLocationOnScreen(location)
                    edge.covered = androidx.compose.ui.geometry.Rect(
                        androidx.compose.ui.geometry.Offset((location[0] - rootX).toFloat(), (location[1] - rootY).toFloat()),
                        androidx.compose.ui.geometry.Size(dialogView.width.toFloat(), dialogView.height.toFloat()))
                    // Some edge-to-edge dialogs receive only the navigation bar inset. Measure
                    // the covered portion in screen coordinates, including already resized dialogs.
                    overlap = if (frame.height() > 0 && dialogView.height > 0) {
                        (location[1] + dialogView.height - frame.bottom).coerceIn(0, dialogView.height)
                    } else 0
                }
                ownerView.viewTreeObserver.addOnGlobalLayoutListener(observer)
                dialogView.viewTreeObserver.addOnGlobalLayoutListener(observer)
                onDispose {
                    ownerView.viewTreeObserver.removeOnGlobalLayoutListener(observer)
                    dialogView.viewTreeObserver.removeOnGlobalLayoutListener(observer)
                }
            }
            val safeArea = WindowInsets.safeDrawing.union(
                WindowInsets(bottom = maxOf(overlap, ownerKeyboard.getBottom(density)))
            ).asPaddingValues()
            val safeSides = safeArea.let { area ->
                val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
                androidx.compose.foundation.layout.PaddingValues.Absolute(area.calculateLeftPadding(direction),
                    area.calculateTopPadding(), area.calculateRightPadding(direction))
            }
            // Use the stable viewport, not the keyboard animation. Changing the parent
            // while Ctrl+Shift+L hides the IME would dispose the focused Mute button.
            val viewport = LocalConfiguration.current
            val alongside = controls != null && viewport.screenHeightDp <= 480 && viewport.screenWidthDp >= 515
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .then(if (fullScreen) Modifier.fillMaxSize() else Modifier.padding(safeSides).consumeWindowInsets(safeArea).widthIn(max = 720.dp))
                    .then(modifier).fillMaxWidth()
                    .onSizeChanged { height = it.height }
                    .onGloballyPositioned { if (!fullScreen) edge.sheet = it.boundsInRoot() }
                    .graphicsLayer {
                        val fraction = visibility.value
                        translationY = if (reducedMotion) dragDisplay else size.height * (1f - fraction) + dragDisplay * fraction
                        alpha = if (reducedMotion) fraction else 1f
                    }
                    .then(if (fullScreen) Modifier.background(Color.Black)
                        else Modifier.clip(shape).background(OrionColors.surface1).drawWithContent {
                            drawContent()
                            // The outline runs along the top and sides only.
                            drawRect(OrionColors.surface1, androidx.compose.ui.geometry.Offset(1.dp.toPx(), size.height - 1.dp.toPx()),
                                androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), 1.dp.toPx()))
                        }.border(.5.dp, OrionColors.glassBorder, shape))
                    .semantics {
                        paneTitle = title
                        dismiss { beginDismiss(); true }
                    }
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta -> drag = (drag + delta).coerceIn(0f, height.toFloat()) },
                        enabled = !closing,
                        onDragStarted = { dragging = true },
                        onDragStopped = { velocity ->
                            dragging = false
                            if (drag >= height / 3f || velocity > velocityThreshold) beginDismiss() else drag = 0f
                        },
                    )
            ) {
            backdrop?.invoke(this)
            Row(Modifier.align(Alignment.Center).then(if (fullScreen) Modifier.padding(safeArea).consumeWindowInsets(safeArea).widthIn(max = 720.dp).fillMaxHeight() else Modifier)
                .fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = (if (alongside) 2.dp else 14.dp) + if (fullScreen) 0.dp else safeArea.calculateBottomPadding())) {
                if (alongside) {
                    // Keep the editor at the same scroll position when sharing stops.
                    Column(Modifier.width(284.dp)
                        .align(Alignment.CenterVertically)) {
                        LiveSheetBar(controls, muteFocus, compact = true)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = if (alongside) 1.dp else 8.dp, bottom = if (alongside) 1.dp else 10.dp)
                        .then(if (showTitle) Modifier else Modifier.focusRequester(sheetFocus).focusable())
                        .size(48.dp, 4.dp).background(OrionColors.surface4, RoundedCornerShape(3.dp)))
                    if (controls != null && !alongside) LiveSheetBar(controls, muteFocus)
                    if (showTitle) Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = headerGap),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // A count fits beside the title. A sentence would squeeze the title, so it goes below.
                        val below = subtitle != null && subtitle.length > 18
                        Column(Modifier.weight(1f)) {
                            Text(title, Modifier.focusRequester(sheetFocus).focusable().semantics { heading() },
                                style = OrionType.sheetTitle, color = OrionColors.label)
                            if (below) Text(subtitle.orEmpty(), Modifier.padding(top = 2.dp), style = OrionType.secondary,
                                color = OrionColors.secondaryLabel)
                        }
                        if (subtitle != null && !below) {
                            Text(subtitle, style = OrionType.secondary, color = OrionColors.secondaryLabel)
                        }
                    }
                    content()
                }
            }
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
    val checked: Boolean = false,
    val dividerAfter: Boolean = false,
)

/** Places the menu beside its button and remembers which corner touches it, so the menu can grow out of there. */
private class MenuPosition : PopupPositionProvider {
    var origin by mutableStateOf(androidx.compose.ui.graphics.TransformOrigin(1f, 0f))

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val edgePad = (windowSize.width / 64).coerceIn(10, 20)
        val gap = (windowSize.height / 200).coerceIn(4, 8)
        val anchorRight = anchorBounds.left + anchorBounds.width / 2 > windowSize.width / 2
        val preferredX = if (anchorRight) anchorBounds.right - popupContentSize.width else anchorBounds.left
        val below = anchorBounds.bottom + gap + popupContentSize.height <= windowSize.height - edgePad
        origin = androidx.compose.ui.graphics.TransformOrigin(if (anchorRight) 1f else 0f, if (below) 0f else 1f)
        val y = if (below) {
            anchorBounds.bottom + gap
        } else {
            anchorBounds.top - gap - popupContentSize.height
        }
        return IntOffset(
            preferredX.coerceIn(edgePad, (windowSize.width - popupContentSize.width - edgePad).coerceAtLeast(edgePad)),
            y.coerceIn(edgePad, (windowSize.height - popupContentSize.height - edgePad).coerceAtLeast(edgePad)),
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
    val shape = RoundedCornerShape(14.dp)
    val motion = rememberOverlayMotion(onDismiss, pop = true)
    val position = remember { MenuPosition() }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val menuWidth = (screenWidthDp * 0.56f).dp.coerceIn(198.dp, 232.dp)
    Popup(popupPositionProvider = position, onDismissRequest = { motion.dismiss() }, properties = PopupProperties(focusable = true)) {
        val focusManager = LocalFocusManager.current
        val firstItem = remember { FocusRequester() }
        Column(
            modifier.width(menuWidth).graphicsLayer {
                val shown = motion.progress.value
                alpha = (shown * 1.5f).coerceIn(0f, 1f)
                transformOrigin = position.origin
                scaleX = .55f + shown * .45f
                scaleY = scaleX
            }.shadow(16.dp, shape).clip(shape)
                .background(OrionColors.glassSolid)
                .border(1.dp, OrionColors.surface4, shape)
                .padding(vertical = 4.dp)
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
                val color = when {
                    action.destructive && !highlighted -> OrionColors.failed
                    highlighted -> OrionColors.onAccent
                    else -> OrionColors.label
                }
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = if (compact) 36.dp else 46.dp)
                        .then(if (index == 0) Modifier.focusRequester(firstItem) else Modifier)
                        // Clickable normally excludes touch-mode focus, including a menu opened by tap.
                        .focusProperties { canFocus = true }
                        .background(when {
                            highlighted -> OrionColors.accent
                            active -> OrionColors.surface3
                            else -> Color.Transparent
                        })
                        .clickable(interactionSource = interaction, indication = null, enabled = !motion.closing, role = Role.Button) {
                            motion.dismiss(action.onClick)
                        }
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            action.label,
                            style = OrionType.body.copy(
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = if (action.checked) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (action.subtitle != null) {
                            Text(
                                action.subtitle,
                                style = OrionType.secondary.copy(fontSize = 11.sp, lineHeight = 14.sp),
                                color = if (action.destructive) OrionColors.failedText.copy(alpha = .85f) else OrionColors.secondaryLabel,
                            )
                        }
                    }
                    if (action.checked) {
                        Icon(OrionIcons.Check, contentDescription = null, Modifier.size(14.dp), tint = OrionColors.accentText)
                    } else if (action.shortcut != null && action.icon == null) {
                        Text(
                            action.shortcut,
                            style = OrionType.code.copy(fontSize = 11.sp),
                            color = if (highlighted) OrionColors.label else OrionColors.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (action.icon != null) {
                        Icon(
                            action.icon,
                            contentDescription = null,
                            Modifier.size(15.dp),
                            tint = if (action.destructive && !highlighted) OrionColors.failed else if (highlighted) Color.White else OrionColors.label.copy(alpha = 0.85f),
                        )
                    }
                }
                if (index < actions.lastIndex) {
                    Spacer(
                        Modifier
                            .padding(
                                vertical = if (action.dividerAfter) 2.dp else 0.dp,
                                horizontal = 12.dp,
                            )
                            .fillMaxWidth()
                            .height(if (action.dividerAfter) 1.dp else .5.dp)
                            .background(Color.White.copy(alpha = if (action.dividerAfter) 0.13f else 0.06f)),
                    )
                }
            }
            FocusOnWindowOpen(firstItem)
        }
    }
}
