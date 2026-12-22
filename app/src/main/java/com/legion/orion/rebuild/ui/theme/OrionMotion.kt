package com.legion.orion.rebuild.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

internal object OrionMotion {
    fun <T> enter(duration: Int = 220) = tween<T>(duration, easing = LinearOutSlowInEasing)
    fun <T> exit(duration: Int = 145) = tween<T>(duration, easing = FastOutLinearInEasing)
    fun <T> move(duration: Int = 240) = tween<T>(duration, easing = FastOutSlowInEasing)

    /** Something growing out of the control that opened it: a menu, a chip, a badge. */
    fun <T> pop() = spring<T>(dampingRatio = .80f, stiffness = 560f)
    /** Something travelling: a sent message, the composer, the session list. Settles with a hint of weight. */
    fun <T> glide() = spring<T>(dampingRatio = .86f, stiffness = 330f)
}

/** Keep a pop-up or alert attached until its exit finishes and run its action once. */
internal class OverlayMotion {
    val progress = Animatable(0f)
    var closing by mutableStateOf(false)
        private set
    private var action: (() -> Unit)? = null

    fun dismiss(after: (() -> Unit)? = null) {
        if (closing) return
        action = after
        closing = true
    }

    fun complete(onDismiss: () -> Unit) {
        val after = action
        action = null
        onDismiss()
        after?.invoke()
    }
}

@Composable
internal fun rememberOverlayMotion(onDismiss: () -> Unit, pop: Boolean = false): OverlayMotion {
    val motion = remember { OverlayMotion() }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(motion.closing) {
        if (motion.closing) {
            motion.progress.animateTo(0f, OrionMotion.exit())
            motion.complete(dismiss)
        } else {
            motion.progress.animateTo(1f, if (pop) OrionMotion.pop() else OrionMotion.enter(175))
        }
    }
    return motion
}
