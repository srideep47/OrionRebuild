package com.legion.orion.rebuild.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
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
internal fun rememberOverlayMotion(onDismiss: () -> Unit): OverlayMotion {
    val motion = remember { OverlayMotion() }
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(motion.closing) {
        if (motion.closing) {
            motion.progress.animateTo(0f, OrionMotion.exit())
            motion.complete(dismiss)
        } else {
            motion.progress.animateTo(1f, OrionMotion.enter(175))
        }
    }
    return motion
}
