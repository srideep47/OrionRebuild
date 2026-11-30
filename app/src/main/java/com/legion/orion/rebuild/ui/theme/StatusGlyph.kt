package com.legion.orion.rebuild.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI

enum class OrionJobState(val label: String) {
    Running("Running"),
    NeedsYou("Needs you"),
    Finished("Finished"),
    Failed("Failed"),
    Interrupted("Interrupted"),
}

@Composable
fun StatusGlyph(state: OrionJobState, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val rotation = if (state == OrionJobState.Running) {
        // Compose's InfiniteTransition suspends when Android's animator duration scale is zero.
        rememberInfiniteTransition(label = "Running job").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 2400, easing = LinearEasing)),
            label = "Status ring rotation",
        )
    } else null

    Image(
        imageVector = state.vector,
        contentDescription = state.label,
        modifier = modifier.size(size).then(
            if (rotation == null) Modifier else Modifier.graphicsLayer { rotationZ = rotation.value }
        ),
    )
}

private val OrionJobState.vector: ImageVector get() = when (this) {
    OrionJobState.Running -> running
    OrionJobState.NeedsYou -> needsYou
    OrionJobState.Finished -> finished
    OrionJobState.Failed -> failed
    OrionJobState.Interrupted -> interrupted
}

// Overview.dc.html uses a 16 x 16 viewport and a 26-unit dash on a circle of radius 6.
private val running by lazy {
    glyph("Running", 16f, 16f) {
        stroke(
            circle(8f, 8f, 6f), 2f, cap = StrokeCap.Round,
            color = OrionColors.running, trimEnd = (26.0 / (2.0 * PI * 6.0)).toFloat(),
        )
    }
}
private val needsYou by lazy {
    glyph("NeedsYou", 16f, 16f) {
        fill(circle(8f, 8f, 7f), OrionColors.needsYou)
        stroke("M8 4.3v4.6", 1.8f, cap = StrokeCap.Round, color = Color.Black)
        fill(circle(8f, 11.6f, 1f), Color.Black)
    }
}
private val finished by lazy {
    glyph("Finished", 16f, 16f) {
        fill(circle(8f, 8f, 7f), OrionColors.finished)
        stroke("M4.8 8.2l2.2 2.2 4.2-4.6", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round, color = Color.Black)
    }
}
private val failed by lazy {
    glyph("Failed", 16f, 16f) {
        fill(circle(8f, 8f, 7f), OrionColors.failed)
        stroke("M5.6 5.6l4.8 4.8M10.4 5.6l-4.8 4.8", 1.8f, cap = StrokeCap.Round, color = Color.Black)
    }
}
private val interrupted by lazy {
    glyph("Interrupted", 16f, 16f) {
        fill(circle(8f, 8f, 7f), OrionColors.interrupted)
        stroke("M6.2 5v6M9.8 5v6", 1.8f, cap = StrokeCap.Round, color = Color.Black)
    }
}
