package com.legion.orion.rebuild.ui.theme

/** Pair a physical Enter press with one release. Text insertion, including paste, never arms it. */
internal class KeypadSubmit {
    private var armed = false
    private var composingPress = false
    private var confirmed = false

    fun reset() {
        armed = false
        composingPress = false
        confirmed = false
    }

    // A single-line field may receive IME Done from a composing physical Enter
    // on key-down. Delay only that explicit action until the same key is up.
    fun deferDone(): Boolean {
        if (!composingPress) return false
        confirmed = true
        return true
    }

    fun down(repeats: Int, composing: Boolean): Boolean {
        if (repeats == 0) {
            armed = !composing
            composingPress = composing
            confirmed = false
        }
        return armed
    }

    fun up(cancelled: Boolean, composing: Boolean, submit: () -> Unit): Boolean {
        val handled = armed || confirmed
        val run = confirmed || (armed && !composing)
        reset()
        if (!cancelled && run) submit()
        return handled
    }
}
