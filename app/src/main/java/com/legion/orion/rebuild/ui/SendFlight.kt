package com.legion.orion.rebuild.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal val BubbleShape = RoundedCornerShape(20.dp)
internal val MessageStyle get() = OrionType.body.copy(fontSize = 16.sp, lineHeight = 23.sp)

/**
 * A sent message is the text the user just typed. It leaves the composer, takes on its bubble and settles
 * where the conversation will show it, even when that conversation is only now opening.
 */
@Stable
internal class SendFlight {
    @Stable
    class Trip(val window: String, val text: String, val from: Rect) {
        var to by mutableStateOf<Rect?>(null)
        val progress = Animatable(0f)
    }

    var trip by mutableStateOf<Trip?>(null)
        private set

    fun launch(window: String, text: String, from: Rect?) {
        // A long message has no single place to travel from. It simply appears.
        trip = if (from == null || text.length > 420 || !android.animation.ValueAnimator.areAnimatorsEnabled()) null
            else Trip(window, text.trim(), from)
    }

    fun land(of: Trip) { if (trip === of) trip = null }
}

internal val LocalSendFlight = staticCompositionLocalOf { SendFlight() }

/** The conversation's own bubble: it waits out of sight and says where the travelling one should land. */
@Composable
internal fun Modifier.landing(window: String, latest: Boolean): Modifier {
    val flight = LocalSendFlight.current
    if (!latest) return this
    return graphicsLayer { alpha = if (flight.trip?.window == window) 0f else 1f }
        .onGloballyPositioned { at: LayoutCoordinates ->
            flight.trip?.takeIf { it.window == window }?.let { trip ->
                val bounds = at.boundsInRoot()
                if (bounds.width > 0f && trip.to != bounds) trip.to = bounds
            }
        }
}

@Composable
internal fun SendFlightLayer(flight: SendFlight, modifier: Modifier = Modifier) {
    val trip = flight.trip ?: return
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(trip) {
        // The keyboard and the opening conversation are both still moving, so the target may move too.
        if (withTimeoutOrNull(1200) { snapshotFlow { trip.to }.first { it != null } } != null)
            trip.progress.animateTo(1f, OrionMotion.glide())
        flight.land(trip)
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.clearAndSetSemantics {}) {
        Text(trip.text, Modifier.layout { measurable, _ ->
            val target = trip.to ?: trip.from
            val at = trip.progress.value
            val width = (trip.from.width + (target.width - trip.from.width) * at.coerceIn(0f, 1f)).roundToInt().coerceAtLeast(1)
            val placed = measurable.measure(Constraints(maxWidth = width))
            layout(placed.width, placed.height) {
                val x = trip.from.left + (target.right - placed.width - trip.from.left) * at
                val y = trip.from.top + (target.top - trip.from.top) * at
                placed.placeWithLayer((x - origin.x).roundToInt(), (y - origin.y).roundToInt())
            }
        }.clip(BubbleShape).background(OrionColors.surface3).padding(horizontal = 15.dp, vertical = 10.dp),
            style = MessageStyle, color = OrionColors.label)
    }
}
