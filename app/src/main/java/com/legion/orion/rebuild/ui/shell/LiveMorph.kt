package com.legion.orion.rebuild.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.legion.orion.rebuild.ui.theme.OrionColors

/** Where the message box was when a call began, in screen pixels. The call grows out of it and folds back into it. */
internal object LiveOrigin {
    var box: Rect? = null
        private set
    fun from(coordinates: LayoutCoordinates?) {
        box = coordinates?.takeIf { it.isAttached }?.let { Rect(it.localToScreen(Offset.Zero), Offset(it.size.width.toFloat(), it.size.height.toFloat()).let { s ->
            androidx.compose.ui.geometry.Size(s.x, s.y) }) }
    }
}

private val Unfold = CubicBezierEasing(.2f, 0f, 0f, 1f)

/** One shape from message box to full call and back, instead of one screen replacing another. */
@Composable
internal fun LiveMorph(visible: Boolean, atBottom: Boolean, content: @Composable () -> Unit) {
    val part = remember { Animatable(0f) }
    LaunchedEffect(visible) { part.animateTo(if (visible) 1f else 0f, tween(if (visible) 380 else STAGE_EXIT, easing = Unfold)) }
    val shown by remember { derivedStateOf { part.value > 0f } }
    if (!visible && !shown) return
    val path = remember { Path() }
    Box(Modifier.fillMaxSize().drawWithContent {
        val p = part.value
        if (p >= 1f) { drawContent(); return@drawWithContent }
        val full = Rect(Offset.Zero, size)
        val bar = LiveOrigin.box?.takeIf { it.overlaps(full) } ?: run {
            val tall = 60.dp.toPx()
            val top = if (atBottom) size.height - tall - 84.dp.toPx() else 44.dp.toPx()
            Rect(12.dp.toPx(), top, size.width - 12.dp.toPx(), top + tall)
        }
        path.rewind()
        path.addRoundRect(RoundRect(lerp(bar, full, p), CornerRadius(lerp(28.dp.toPx(), 36.dp.toPx() * (1f - p), p))))
        clipPath(path) {
            drawRect(lerp(OrionColors.surface1, Color.Black, p))
            this@drawWithContent.drawContent()
        }
    }) {
        // The words and buttons arrive once there is room for them.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((part.value - .25f) / .5f).coerceIn(0f, 1f) }) { content() }
    }
}
