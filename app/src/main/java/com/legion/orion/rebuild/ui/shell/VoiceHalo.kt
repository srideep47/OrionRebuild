package com.legion.orion.rebuild.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.sqrt

// A single scalar per buffer. No voice samples or transcripts are stored by the meter.
internal fun micLevel(bytes: ByteArray, count: Int, from: Int = 0): Float {
    var peak = 0
    var i = from
    while (i + 1 < from + count) {
        val sample = (bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 255)
        peak = maxOf(peak, abs(sample))
        i += 8
    }
    return sqrt(peak / 32768f)
}

/** No timer when idle. Only the draw layer reads animation frames. */
@Composable
internal fun VoiceHalo(diameter: Int, meter: StateFlow<Float>? = null) {
    val level = meter?.collectAsState()?.value ?: 0f
    val pulse = animateFloatAsState(level, tween(110), label = "Microphone level")
    Box(Modifier.size(diameter.dp).drawWithCache {
        val radius = size.minDimension / 2f
        val glow = Brush.radialGradient(listOf(Color(0xAA456BFF), Color(0x444589FF), Color.Transparent))
        val rim = Brush.sweepGradient(listOf(Color(0xFF8BC6FF), Color(0x99685BFF),
            Color(0xFFB39AFB), Color(0xFF6AE1FF), Color(0xFF8BC6FF)))
        onDrawBehind {
            val strength = pulse.value
            drawCircle(glow, radius)
            repeat(3) { index ->
                val width = radius * (.66f + .085f * index + strength * .15f)
                val height = width * (.88f - .14f * strength)
                rotate(index * 56f + strength * 32f) {
                    drawOval(rim, center - Offset(width, height),
                        androidx.compose.ui.geometry.Size(width * 2, height * 2),
                        alpha = .8f - .21f * index, style = Stroke(1.3.dp.toPx()))
                }
            }
        }
    }, contentAlignment = Alignment.Center) {
        AssistantOrb(diameter / 2)
    }
}

@Composable
internal fun VoiceWave(color: Color = com.legion.orion.rebuild.ui.theme.OrionColors.onAccent, size: Int = 20) {
    androidx.compose.foundation.Canvas(Modifier.size(size.dp)) {
        val step = this.size.width / 6
        for (index in 1..5) {
            val amplitude = step * when (index) { 2 -> 1.7f; 3 -> 2.5f; 4 -> 1.25f; else -> .7f }
            drawLine(color, Offset(step * index, center.y - amplitude),
                Offset(step * index, center.y + amplitude), step * .55f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}
