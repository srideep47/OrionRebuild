package com.legion.orion.rebuild.ui

/**
 * One Android launcher returns a Boolean with no request ID. Keep a cancelled request
 * in flight until its result drains, without retaining its session or allowing reuse.
 * Called on the main thread only.
 */
internal class VoicePermission<T : Any> {
    private var owner: T? = null
    var inFlight = false
        private set
    val pending get() = owner != null

    fun request(target: T, launch: () -> Unit): Boolean {
        if (inFlight) return false
        inFlight = true
        owner = target
        try {
            launch()
        } catch (_: IllegalStateException) {
            finish()
            return false
        }
        return true
    }

    fun cancel() { owner = null }

    fun finish(): T? {
        inFlight = false
        return owner.also { owner = null }
    }
}
