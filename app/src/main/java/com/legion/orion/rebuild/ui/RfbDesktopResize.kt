package com.legion.orion.rebuild.ui

import java.nio.ByteBuffer
import kotlin.math.sqrt

internal data class DesktopResolution(val width: Int, val height: Int) {
    val supported: Boolean
        get() = width in 1..MAX_EDGE && height in 1..MAX_EDGE && width * height <= MAX_PIXELS

    companion object {
        private const val MAX_EDGE = 4096
        private const val MAX_PIXELS = 4_194_304

        fun fit(width: Int, height: Int): DesktopResolution {
            val scale = minOf(1.0, MAX_EDGE.toDouble() / width, MAX_EDGE.toDouble() / height,
                sqrt(MAX_PIXELS / (width.toDouble() * height)))
            return DesktopResolution((width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1))
        }
    }
}

internal data class RfbScreen(val id: Int, val flags: Int)

/** Negotiates the single screen owned by an Orion Linux app window. */
internal class RfbDesktopResize(private val send: (ByteArray) -> Unit) {
    private var desired: DesktopResolution? = null
    private var actual: DesktopResolution? = null
    private var screen: RfbScreen? = null
    private var pending: DesktopResolution? = null
    private var rejected: DesktopResolution? = null

    @Synchronized
    fun viewportChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val size = DesktopResolution.fit(width, height)
        if (desired == size) return
        desired = size
        rejected = null
        requestIfNeeded()
    }

    @Synchronized
    fun layoutReceived(size: DesktopResolution, screen: RfbScreen?, reply: Boolean, accepted: Boolean) {
        if (reply) {
            rejected = if (accepted) null else pending
            pending = null
        }
        if (accepted) {
            actual = size
            this.screen = screen
        }
        requestIfNeeded()
    }

    @Synchronized
    fun disconnected() {
        actual = null
        screen = null
        pending = null
        rejected = null
    }

    private fun requestIfNeeded() {
        val target = desired ?: return
        val output = screen ?: return
        if (pending != null || target == actual || target == rejected) return
        pending = target
        send(ByteBuffer.allocate(24)
            .put(251.toByte()).put(0)
            .putShort(target.width.toShort()).putShort(target.height.toShort())
            .put(1).put(0)
            .putInt(output.id).putShort(0).putShort(0)
            .putShort(target.width.toShort()).putShort(target.height.toShort())
            .putInt(output.flags).array())
    }
}
