package com.legion.orion.rebuild.ui.theme

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * iOS-style press feedback: the pressed control brightens slightly, with no ripple.
 * Installed as the app-wide indication in [OrionTheme].
 */
object PressHighlight : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressHighlightNode(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 0x0510
}

private class PressHighlightNode(private val source: InteractionSource) : androidx.compose.ui.Modifier.Node(), DrawModifierNode {
    private val brightness = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            brightness.snapTo(0f)
            val active = mutableSetOf<PressInteraction.Press>()
            var pressed = false
            var animation: Job? = null
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> active += interaction
                    is PressInteraction.Release -> active -= interaction.press
                    is PressInteraction.Cancel -> active -= interaction.press
                }
                val next = active.isNotEmpty()
                if (next != pressed) {
                    pressed = next
                    animation?.cancel()
                    animation = launch {
                        val alpha = if (next) .12f else 0f
                        if (!ValueAnimator.areAnimatorsEnabled()) brightness.snapTo(alpha)
                        else brightness.animateTo(alpha, if (next) OrionMotion.enter(75) else OrionMotion.exit(135))
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = brightness.value
        if (alpha > 0f) drawRect(Color.White.copy(alpha = alpha))
    }
}

data class AlertAction(
    val label: String,
    val onClick: () -> Unit,
    val primary: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * An iOS alert: a compact centred card with a bold title, a short message, optional content such as a text
 * field, and full-width buttons separated by hairlines. Two actions sit side by side; more stack vertically.
 */
@Composable
fun OrionAlert(
    title: String,
    onDismiss: () -> Unit,
    actions: List<AlertAction>,
    message: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val motion = rememberOverlayMotion(onDismiss)
    Dialog(onDismissRequest = { motion.dismiss() }) {
        Column(
            Modifier.width(304.dp).graphicsLayer {
                alpha = motion.progress.value
                scaleX = .96f + alpha * .04f
                scaleY = scaleX
            }.shadow(28.dp, OrionShapes.alert).clip(OrionShapes.alert)
                .background(OrionColors.surface2.copy(alpha = 0.96f))
                .border(.5.dp, OrionColors.glassBorder, OrionShapes.alert)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, style = OrionType.rowTitle.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.label, textAlign = TextAlign.Center)
                if (message != null) Text(message, style = OrionType.body.copy(fontSize = 14.sp, lineHeight = 19.sp),
                    color = OrionColors.label.copy(alpha = .84f), textAlign = TextAlign.Center)
                if (content != null) {
                    Spacer(Modifier.height(2.dp))
                    content()
                }
            }
            val side = actions.size == 2
            if (side) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEach { action ->
                        AlertButton(action, Modifier.weight(1f).height(44.dp), motion)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEach { action ->
                        AlertButton(action, Modifier.fillMaxWidth().height(44.dp), motion)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertButton(action: AlertAction, modifier: Modifier, motion: OverlayMotion) {
    val bg = when {
        !action.enabled -> OrionColors.surface3.copy(alpha = 0.55f)
        action.destructive -> OrionColors.failed
        action.primary -> OrionColors.accent
        else -> Color(0xFF787880).copy(alpha = 0.24f)
    }
    val fg = when {
        !action.enabled -> OrionColors.secondaryLabel
        action.destructive || action.primary -> Color.White
        else -> OrionColors.label
    }
    Box(
        modifier.clip(CircleShape)
            .background(bg)
            .clickable(enabled = action.enabled && !motion.closing, role = Role.Button) { motion.dismiss(action.onClick) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            action.label,
            style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = if (action.primary || action.destructive) FontWeight.SemiBold else FontWeight.Medium),
            color = fg,
            maxLines = 1,
        )
    }
}

/** Only keep a selection between mounts. Composition still belongs to the current IME. */
class FieldCursor {
    var range: TextRange? = null
    fun forText(text: String): TextRange = range?.takeIf { it.max <= text.length } ?: TextRange(text.length)
}

/** The single-line field used inside alerts and grouped forms. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun OrionField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    mono: Boolean = false,
    focus: Boolean = false,
    fill: Color = OrionColors.surface1,
    leading: (@Composable () -> Unit)? = null,
    clearable: Boolean = true,
    password: Boolean = false,
    interceptEnterBeforeIme: Boolean = false,
    cursor: FieldCursor? = null,
    maxVisibleLines: Int = 1,
    onDone: (() -> Unit)? = null,
) {
    val requester = remember { FocusRequester() }
    // A field in a sheet or alert can compose before its window has focus; ask once the window is ready.
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var focused by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (focus && !focused) LaunchedEffect(windowFocused) {
        if (windowFocused) runCatching { requester.requestFocus(); focused = true }
    }
    val style = (if (mono) OrionType.code.copy(fontSize = 15.sp) else OrionType.body.copy(fontSize = 15.sp)).copy(color = OrionColors.label)
    val shape = RoundedCornerShape(12.dp)
    val field = modifier.fillMaxWidth().heightIn(min = 42.dp).focusRequester(requester).clip(shape)
        .background(fill)
        // A clear field sits inside a box that already has an edge.
        .then(if (fill == Color.Transparent) Modifier else Modifier.border(.5.dp, Color.White.copy(alpha = 0.08f), shape))
        .padding(horizontal = 12.dp, vertical = 10.dp)
    val decorate: @Composable (@Composable () -> Unit) -> Unit = { input ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            leading?.invoke()
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = OrionColors.secondaryLabel.copy(alpha = .85f)))
                input()
            }
            if (clearable && value.isNotEmpty()) {
                Box(
                    Modifier.size(28.dp, 22.dp).clip(CircleShape)
                        .clickable(role = Role.Button) { onChange("") }
                        .semantics { contentDescription = "Clear text" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OrionIcons.ClearCircle, null, Modifier.size(20.dp), tint = OrionColors.secondaryLabel.copy(alpha = 0.72f))
                }
            }
        }
    }
    if (onDone != null && !password) {
        // Some keyboards translate keypad Enter into committed newline text before
        // normal key dispatch. Only intercept a physical key outside composition.
        fun snapshot() = TextFieldValue(value, cursor?.forText(value) ?: TextRange(value.length))
        var selection by remember(cursor) { androidx.compose.runtime.mutableStateOf(snapshot()) }
        val editing = if (selection.text == value) selection else snapshot()
        androidx.compose.runtime.SideEffect { if (selection != editing) selection = editing }
        val keypad = remember { KeypadSubmit() }
        val enter = remember { KeypadSubmit() }
        BasicTextField(
            value = editing,
            onValueChange = { next ->
                selection = next
                if (next.text != value) onChange(next.text)
                cursor?.range = next.selection
            },
            modifier = field.onFocusChanged {
                if (!it.isFocused) {
                    enter.reset()
                    keypad.reset()
                }
            }.onPreviewKeyEvent { event ->
                // Keep Enter up with the field. Changing focus on down lets the dialog
                // scrim receive the release and dismiss a search or command review.
                val submit = when (event.key) {
                    Key.Enter -> enter
                    Key.NumPadEnter -> keypad
                    else -> return@onPreviewKeyEvent false
                }
                val native = event.nativeKeyEvent
                when (event.type) {
                    KeyEventType.KeyDown -> submit.down(native.repeatCount, selection.composition != null) ||
                        event.key == Key.NumPadEnter
                    KeyEventType.KeyUp -> submit.up(native.isCanceled, selection.composition != null, onDone) ||
                        event.key == Key.NumPadEnter
                    else -> false
                }
            }.onPreInterceptKeyBeforeSoftKeyboard { event ->
                val submit = when {
                    event.key == Key.NumPadEnter -> keypad
                    interceptEnterBeforeIme && event.key == Key.Enter -> enter
                    else -> return@onPreInterceptKeyBeforeSoftKeyboard false
                }
                // Let the IME finish composing first. Only track composition on keys
                // actually delivered to the field, never keys swallowed by the IME.
                if (event.type == KeyEventType.KeyDown && selection.composition != null)
                    return@onPreInterceptKeyBeforeSoftKeyboard false
                val native = event.nativeKeyEvent
                when (event.type) {
                    KeyEventType.KeyDown -> submit.down(native.repeatCount, false)
                    KeyEventType.KeyUp -> submit.up(native.isCanceled, selection.composition != null, onDone)
                    else -> false
                }
            },
            singleLine = maxVisibleLines == 1, maxLines = maxVisibleLines,
            textStyle = style, cursorBrush = SolidColor(OrionColors.accent),
            keyboardOptions = keyboard.copy(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                if (!enter.deferDone() && !keypad.deferDone()) onDone()
            }),
            decorationBox = decorate,
        )
        return
    }
    BasicTextField(
        value, onChange, field,
        singleLine = true, textStyle = style, cursorBrush = SolidColor(OrionColors.accent),
        keyboardOptions = if (password) KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false
        ) else keyboard,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        decorationBox = decorate,
    )
}

/**
 * Hardware-accelerated iOS 27 8-tick radial capsule activity spinner (Figma node 5433:20645).
 * Draws directly in one Canvas with zero per-frame object allocations.
 */
@Composable
fun OrionActivitySpinner(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    color: Color = OrionColors.secondaryLabel,
) {
    val transition = rememberInfiniteTransition(label = "iOSActivitySpinner")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart),
        label = "TickPhase",
    )
    Canvas(modifier.size(size)) {
        val activeTick = phase.toInt() % 8
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val radius = this.size.minDimension * 0.5f
        val innerR = radius * 0.44f
        val outerR = radius * 0.90f
        val strokeW = (radius * 0.24f).coerceAtLeast(1.3f)
        for (i in 0 until 8) {
            val delta = (activeTick - i + 8) % 8
            val alpha = 1.0f - delta * 0.12f
            val angleRad = (i * 45.0 - 90.0) * (PI / 180.0)
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            drawLine(
                color = color.copy(alpha = (color.alpha * alpha).coerceIn(0.12f, 1f)),
                start = Offset(cx + cosA * innerR, cy + sinA * innerR),
                end = Offset(cx + cosA * outerR, cy + sinA * outerR),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Hardware-accelerated iOS 27 4dp capsule linear progress bar (Figma node 5433:20646).
 * Supports both determinate (`progress != null`) and smooth gliding indeterminate mode.
 */
@Composable
fun OrionLinearProgress(
    progress: Float? = null,
    modifier: Modifier = Modifier,
    color: Color = OrionColors.accent,
    trackColor: Color = OrionColors.progressTrack,
) {
    val indeterminatePhase = if (progress == null) {
        val transition = rememberInfiniteTransition(label = "iOSLinearProgress")
        transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "BarSlide",
        ).value
    } else 0f
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val radius = CornerRadius(this.size.height * 0.5f, this.size.height * 0.5f)
        drawRoundRect(color = trackColor, cornerRadius = radius)
        if (progress != null) {
            val clamped = progress.coerceIn(0f, 1f)
            if (clamped > 0f) {
                drawRoundRect(
                    color = color,
                    size = Size(this.size.width * clamped, this.size.height),
                    cornerRadius = radius,
                )
            }
        } else {
            val segW = this.size.width * 0.34f
            val startX = (indeterminatePhase * this.size.width).coerceAtLeast(0f)
            val endX = ((indeterminatePhase * this.size.width) + segW).coerceAtMost(this.size.width)
            if (endX > startX) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(startX, 0f),
                    size = Size(endX - startX, this.size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

/** Hairline iOS 27 separator. */
@Composable
fun OrionDivider(modifier: Modifier = Modifier, color: Color = OrionColors.separatorVibrant) {
    Spacer(modifier.fillMaxWidth().height(.5.dp).background(color))
}

/** An iOS switch: green track when on, white thumb that slides. */
@Composable
fun OrionSwitch(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val track by animateColorAsState(if (checked) OrionColors.finished else Color(0xFF39393D), tween(180), label = "track")
    val offset by animateDpAsState(if (checked) 22.dp else 2.dp, tween(180), label = "thumb")
    Box(modifier.size(51.dp, 31.dp).clip(CircleShape).background(track)
        .then(if (onChange != null) Modifier.clickable(role = Role.Switch) { onChange(!checked) } else Modifier)
        .semantics { role = Role.Switch; stateDescription = if (checked) "On" else "Off" }) {
        Box(Modifier.padding(start = offset).align(Alignment.CenterStart).size(27.dp)
            .shadow(3.dp, CircleShape).background(Color.White, CircleShape))
    }
}

/** The capsule toast that replaces Android's snackbar. */
@Composable
fun OrionToast(text: String, onDismiss: () -> Unit) {
    Row(Modifier.padding(horizontal = 24.dp).shadow(16.dp, OrionShapes.pill).clip(OrionShapes.pill)
        .background(Color(0xF23A3A3C)).clickable(onClick = onDismiss).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = OrionType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = OrionColors.label,
            maxLines = 3, textAlign = TextAlign.Center)
    }
}
