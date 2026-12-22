package com.legion.orion.rebuild.ui

/** RFB keeps one framebuffer request in flight while an Android window can display frames. */
internal class RfbFrameDemand(private val request: (incremental: Boolean) -> Unit) {
    private val lock = Object()
    private var visible = false
    private var connected = false
    private var pending = false
    private var needsFullFrame = true
    private var closed = false

    fun awaitVisibility(): Boolean = synchronized(lock) {
        while (!visible && !closed) lock.wait()
        !closed
    }

    fun isVisible(): Boolean = synchronized(lock) { visible && !closed }

    fun setVisible(value: Boolean): Boolean = synchronized(lock) {
        if (visible == value || closed) return@synchronized false
        visible = value
        if (value) {
            lock.notifyAll()
            requestIfNeeded()
        }
        true
    }

    fun setConnected(value: Boolean) = synchronized(lock) {
        connected = value
        pending = false
        needsFullFrame = true
        requestIfNeeded()
    }

    fun received(refresh: Boolean) = synchronized(lock) {
        pending = false
        needsFullFrame = needsFullFrame || refresh
        requestIfNeeded()
    }

    fun close() = synchronized(lock) {
        closed = true
        lock.notifyAll()
    }

    private fun requestIfNeeded() {
        if (!visible || !connected || pending || closed) return
        pending = true
        val incremental = !needsFullFrame
        needsFullFrame = false
        request(incremental)
    }
}
