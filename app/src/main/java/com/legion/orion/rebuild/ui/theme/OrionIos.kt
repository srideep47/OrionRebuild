package com.legion.orion.rebuild.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
    private var pressed = false

    override fun onAttach() {
        coroutineScope.launch {
            val active = mutableListOf<PressInteraction.Press>()
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> active += interaction
                    is PressInteraction.Release -> active -= interaction.press
                    is PressInteraction.Cancel -> active -= interaction.press
                }
                val next = active.isNotEmpty()
                if (next != pressed) { pressed = next; invalidateDraw() }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressed) drawRect(Color.White.copy(alpha = .12f))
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
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(290.dp).shadow(24.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF2C2C2E))) {
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label, textAlign = TextAlign.Center)
                if (message != null) Text(message, style = OrionType.body.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = OrionColors.label.copy(alpha = .85f), textAlign = TextAlign.Center)
                if (content != null) {
                    Spacer(Modifier.height(6.dp))
                    content()
                }
            }
            val side = actions.size == 2
            Hairline()
            if (side) Row(Modifier.fillMaxWidth().height(46.dp)) {
                AlertButton(actions[0], Modifier.weight(1f).fillMaxHeight(), onDismiss)
                Spacer(Modifier.width(.5.dp).fillMaxHeight().background(OrionColors.separator))
                AlertButton(actions[1], Modifier.weight(1f).fillMaxHeight(), onDismiss)
            } else actions.forEachIndexed { i, action ->
                if (i > 0) Hairline()
                AlertButton(action, Modifier.fillMaxWidth().height(46.dp), onDismiss)
            }
        }
    }
}

@Composable
private fun Hairline() = Spacer(Modifier.fillMaxWidth().height(.5.dp).background(OrionColors.separator))

@Composable
private fun AlertButton(action: AlertAction, modifier: Modifier, dismiss: () -> Unit) {
    Box(modifier.clickable(enabled = action.enabled, role = Role.Button) { dismiss(); action.onClick() },
        contentAlignment = Alignment.Center) {
        Text(action.label, style = OrionType.body.copy(fontSize = 17.sp,
            fontWeight = if (action.primary) FontWeight.SemiBold else FontWeight.Normal),
            color = when {
                !action.enabled -> OrionColors.secondaryLabel
                action.destructive -> OrionColors.failed
                else -> OrionColors.accent
            })
    }
}

/** The single-line field used inside alerts and grouped forms. */
@Composable
fun OrionField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    mono: Boolean = false,
    focus: Boolean = false,
    fill: Color = Color(0xFF1C1C1E),
) {
    val requester = remember { FocusRequester() }
    // A field in a sheet or alert can compose before its window has focus; ask once the window is ready.
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var focused by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (focus && !focused) LaunchedEffect(windowFocused) {
        if (windowFocused) runCatching { requester.requestFocus(); focused = true }
    }
    val style = (if (mono) OrionType.code.copy(fontSize = 15.sp) else OrionType.body.copy(fontSize = 15.sp)).copy(color = OrionColors.label)
    BasicTextField(value, onChange, modifier.fillMaxWidth().focusRequester(requester).clip(RoundedCornerShape(9.dp))
        .background(fill).padding(horizontal = 10.dp, vertical = 10.dp),
        singleLine = true, textStyle = style, cursorBrush = SolidColor(OrionColors.accent), keyboardOptions = keyboard,
        decorationBox = { input ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = OrionColors.secondaryLabel.copy(alpha = .5f)))
                input()
            }
        })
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
