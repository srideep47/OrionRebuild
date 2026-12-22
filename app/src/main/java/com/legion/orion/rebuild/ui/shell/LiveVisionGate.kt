package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class FrameState(val label: String) {
    Waiting("waiting for frame"), Queued("frame queued"), Paused("paused"), Throttled("slowed by network")
}

internal fun Vision.indicator(state: FrameState): String? = when (this) {
    // The status is itself visible to screen capture. Keep it stable between refreshes.
    Vision.Screen -> if (state == FrameState.Queued) "Screen sharing" else "Screen " + state.label
    Vision.Front -> "Front camera " + state.label
    Vision.Rear -> "Rear camera " + state.label
    Vision.Off -> null
}

/** Main-thread selection. Every focus loss revokes even a frame already encoding on a worker. */
internal class LiveVisionGate(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var focused = false
    var source by mutableStateOf(Vision.Off)
        private set
    var capture by mutableStateOf<Capture?>(null)
        private set

    fun focus(value: Boolean) {
        if (focused == value) return
        focused = value
        select(source)
    }

    fun select(value: Vision) {
        capture?.revoke()
        source = value
        capture = if (focused && value != Vision.Off) Capture(if (value == Vision.Screen) nowMs else null) else null
    }

    class Capture(private val screenClock: (() -> Long)? = null) {
        private var previous: ByteArray? = null
        private var queuedAt = 0L
        @Volatile var valid = true
            private set

        var state by mutableStateOf(FrameState.Waiting)
            private set

        // Compare exact JPEG bytes before allocating Base64 or a JSON message. A skipped frame
        // never moves the refresh deadline. Camera captures always pass through.
        @Synchronized fun needsUpload(jpeg: ByteArray): Boolean {
            if (!valid) return false
            val clock = screenClock ?: return true
            val last = previous ?: return true
            return clock() - queuedAt !in 0L until 5000L || !last.contentEquals(jpeg)
        }

        @Synchronized fun report(next: FrameState, jpeg: ByteArray? = null) {
            if (!valid) return
            if (screenClock != null && next == FrameState.Queued && jpeg != null &&
                jpeg.size in 1..LiveUplink.JPEG_LIMIT) {
                previous = jpeg.copyOf()
                queuedAt = screenClock()
            } else {
                previous = null
            }
            state = next
        }

        @Synchronized fun freshScreen(): Boolean =
            valid && state == FrameState.Queued && previous != null && screenClock != null &&
                screenClock() - queuedAt in 0L..7_000L

        @Synchronized fun revoke() {
            valid = false
            previous = null
            state = FrameState.Paused
        }

        // Only enqueue under the lock. JPEG and wire encoding happen outside it.
        @Synchronized fun enqueue(send: () -> Unit) {
            if (valid) send()
        }
    }
}
