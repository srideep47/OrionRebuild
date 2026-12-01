package com.legion.orion.rebuild.ui.shell

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs

@Composable
internal fun OsHomeIndicator(
    home: () -> Unit, switcher: () -> Unit, cycle: (Int) -> Unit, assistant: () -> Unit,
    search: () -> Unit, notifications: () -> Unit, controls: () -> Unit, launcher: () -> Unit,
    returnAction: CustomAccessibilityAction?,
) {
    val goHome by rememberUpdatedState(home)
    val openApps by rememberUpdatedState(switcher)
    val switch by rememberUpdatedState(cycle)
    val ask by rememberUpdatedState(assistant)
    Box(Modifier.fillMaxWidth().height(44.dp).semantics {
        role = Role.Button
        contentDescription = "Navigation bar"
        onClick("Home") { home(); true }
        onLongClick("Assistant") { assistant(); true }
        customActions = listOf(
            CustomAccessibilityAction("Open apps") { switcher(); true },
            CustomAccessibilityAction("Previous app") { cycle(-1); true },
            CustomAccessibilityAction("Next app") { cycle(1); true },
            CustomAccessibilityAction("Search") { search(); true },
            CustomAccessibilityAction("Notifications") { notifications(); true },
            CustomAccessibilityAction("Control Center") { controls(); true },
            CustomAccessibilityAction("Open launcher") { launcher(); true },
        ) + listOfNotNull(returnAction)
    }.pointerInput(Unit) {
        val threshold = 32.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var moved = false
            var raised = false
            var anchor = down.position
            var deadline: Long? = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
            var held = false
            while (true) {
                val wait = deadline?.let { (it - SystemClock.uptimeMillis()).coerceAtLeast(0) }
                val event = if (wait == null) awaitPointerEvent() else withTimeoutOrNull(wait) { awaitPointerEvent() }
                if (event == null) {
                    if (raised) openApps() else ask()
                    held = true
                    break
                }
                val point = event.changes.firstOrNull { it.id == down.id } ?: break
                if (event.changes.count { it.pressed } > 1) break
                val distance = point.position - down.position
                if (distance.getDistance() > viewConfiguration.touchSlop) moved = true
                val above = distance.y < -threshold && -distance.y > abs(distance.x)
                if (above && (!raised || (point.position - anchor).getDistance() > viewConfiguration.touchSlop)) {
                    deadline = point.uptimeMillis + 260L
                    anchor = point.position
                } else if (!above && moved) deadline = null
                raised = above
                point.consume()
                if (!point.pressed) {
                    when {
                        raised -> goHome()
                        abs(distance.x) > threshold && abs(distance.x) > abs(distance.y) -> switch(if (distance.x < 0) 1 else -1)
                        !moved -> goHome()
                    }
                    break
                }
            }
            if (held) do {
                val release = awaitPointerEvent()
                release.changes.forEach { it.consume() }
            } while (release.changes.any { it.pressed })
        }
    }, contentAlignment = Alignment.BottomCenter) {
        Spacer(Modifier.padding(bottom = 8.dp).width(134.dp).height(5.dp).background(Color.White.copy(alpha = .8f), CircleShape))
    }
}

/** Widget pages only accept Search when the gesture starts at the top of their own scroll range. */
@Composable
internal fun Modifier.osPullDown(edgeOnly: Boolean, enabled: Boolean, canStart: () -> Boolean = { true },
                                 onPull: (fromLeft: Boolean) -> Unit): Modifier {
    val start by rememberUpdatedState(canStart)
    val open by rememberUpdatedState(onPull)
    return if (!enabled) this else pointerInput(edgeOnly) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val edge = down.position.y <= 36.dp.toPx()
            if (edge != edgeOnly || !start()) return@awaitEachGesture
            while (true) {
                val point = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!point.pressed || point.isConsumed) break
                val offset = point.position - down.position
                if ((abs(offset.x) > 24.dp.toPx() && abs(offset.x) > abs(offset.y)) || offset.y < -viewConfiguration.touchSlop) break
                if (offset.y >= 64.dp.toPx()) {
                    point.consume()
                    open(down.position.x < size.width / 2f)
                    break
                }
            }
        }
    }
}
