package com.legion.orion.rebuild.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.legion.orion.rebuild.ui.theme.*
import kotlin.math.roundToInt

internal val ComposerShape = RoundedCornerShape(27.dp)

/** The rounded box every message is written in, on Home and in a session. */
@Composable
internal fun ComposerBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(ComposerShape).background(OrionColors.surface1)
        .border(1.dp, Color.White.copy(alpha = .09f), ComposerShape).padding(6.dp), content = content)
}

/**
 * One line at rest. While writing it grows into two rows: the text on top and the choices that
 * belong to this message below, sliding out from behind the first button. Only layout reads the animation.
 */
@Composable
internal fun MorphComposer(
    expanded: Boolean,
    field: @Composable () -> Unit,
    lead: @Composable () -> Unit,
    chips: @Composable () -> Unit,
    trail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val grow = animateFloatAsState(if (expanded) 1f else 0f, OrionMotion.glide(), label = "Composer")
    Layout(
        contents = listOf({ Box { field() } }, { Box { lead() } }, { Box { chips() } }, { Row { trail() } }),
        modifier = modifier.fillMaxWidth(),
    ) { (fields, leads, chipRow, trails), constraints ->
        val width = constraints.maxWidth
        val free = Constraints(maxWidth = width)
        val first = leads.first().measure(free)
        val last = trails.first().measure(free)
        val beside = (width - first.width - last.width).coerceAtLeast(0)
        val options = chipRow.first().measure(Constraints(maxWidth = beside))
        val textWidth = if (expanded) width else beside
        val text = fields.first().measure(Constraints(minWidth = textWidth, maxWidth = textWidth))
        val row = maxOf(first.height, last.height, 44.dp.roundToPx())
        val rest = maxOf(row, text.height)
        val at = grow.value.coerceIn(0f, 1.05f)
        val height = lerp(rest.toFloat(), (text.height + row).toFloat(), at).roundToInt()
        layout(width, height) {
            val bottom = height - row
            text.place(lerp(first.width.toFloat(), 0f, at).roundToInt().coerceAtLeast(0),
                lerp((rest - text.height) / 2f, 0f, at).roundToInt().coerceAtLeast(0))
            if (at > .01f) options.placeWithLayer(first.width - ((1f - at) * 26.dp.toPx()).roundToInt().coerceAtLeast(0),
                bottom + (row - options.height) / 2) { alpha = ((at - .25f) / .75f).coerceIn(0f, 1f) }
            first.place(0, bottom + (row - first.height) / 2)
            last.place(width - last.width, bottom + (row - last.height) / 2)
        }
    }
}

/** A choice inside the composer: which agent, which project, which model. */
@Composable
internal fun ComposerChip(label: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                          detail: String? = null, leading: (@Composable () -> Unit)? = null) {
    Row(modifier.height(40.dp).clip(OrionShapes.pill).background(OrionColors.surface2)
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description }.padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        leading?.invoke()
        Text(label, Modifier.weight(1f, fill = false), style = OrionType.body.copy(fontSize = 14.sp), color = OrionColors.label,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = OrionType.secondary.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal enum class SendMode { Voice, Send, Stop }

/** One button in one place. Its picture changes with what a tap would do. */
@Composable
internal fun SendButton(mode: SendMode, enabled: Boolean, voiceLabel: String, voice: ImageVector, onClick: () -> Unit) {
    val label = when (mode) { SendMode.Voice -> voiceLabel; SendMode.Send -> "Send"; SendMode.Stop -> "Stop" }
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).background(if (enabled) OrionColors.label else OrionColors.surface3, CircleShape))
        AnimatedContent(mode, transitionSpec = {
            (fadeIn(OrionMotion.enter(120)) + scaleIn(OrionMotion.pop(), initialScale = .3f)) togetherWith
                (fadeOut(OrionMotion.exit(80)) + scaleOut(OrionMotion.exit(90), targetScale = .3f))
        }, label = "Send") { shown ->
            val ink = if (enabled) OrionColors.bg else OrionColors.secondaryLabel
            when (shown) {
                SendMode.Stop -> Box(Modifier.size(14.dp).background(ink, RoundedCornerShape(4.dp)))
                SendMode.Send -> Icon(OrionIcons.Send, null, Modifier.size(19.dp), tint = ink)
                SendMode.Voice -> Icon(voice, null, Modifier.size(20.dp), tint = ink)
            }
        }
    }
}
