package com.legion.orion.rebuild.ui.shell

import okhttp3.WebSocket

/** Media messages contain only ASCII JSON, MIME labels and Base64. Length equals encoded byte count. */
internal class LiveUplink(private val socket: WebSocket) {
    companion object {
        const val LIMIT = 192_000L
        const val VIDEO_LIMIT = LIMIT - 48_000
        const val VIDEO_BACKLOG = 32_000L
        const val JPEG_LIMIT = 96_000
    }

    // Encode outside the lock. Serialize the final queue check and send across both producers.
    // A skipped video frame is harmless. A failed send or missing audio invalidates the turn.
    @Synchronized fun send(message: String): Boolean =
        message.length <= LIMIT - socket.queueSize() && socket.send(message)

    @Synchronized fun video(message: String): FrameState? {
        val queued = socket.queueSize()
        if (queued >= VIDEO_BACKLOG || message.length > VIDEO_LIMIT - queued) return FrameState.Throttled
        return if (socket.send(message)) FrameState.Queued else null
    }
}
