package com.legion.orion.rebuild.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One per chat. Repeated taps must not carry through to a second prompt in the same position. */
internal class ApprovalGuard(
    private val now: () -> Long = android.os.SystemClock::uptimeMillis,
    private val interval: Long = android.view.ViewConfiguration.getDoubleTapTimeout().toLong(),
) {
    class Review(val option: PermissionOption, val readyAt: Long)
    private var owner: PermissionItem? = null
    private var blockedUntil = 0L
    var review by mutableStateOf<Review?>(null)
        private set

    fun attach(item: PermissionItem) {
        owner = item
        review = null
    }

    fun detach(item: PermissionItem) {
        if (owner === item) {
            owner = null
            review = null
        }
    }

    fun cancel(expected: Review) {
        if (review === expected) review = null
    }

    fun select(item: PermissionItem, option: PermissionOption, choose: (String) -> Unit) {
        if (owner !== item || review != null || item.chosen != null || now() < blockedUntil) return
        if (item.options.singleOrNull { it.id == option.id } != option) return
        if (option.kind == "allow_once" || option.kind == "reject_once") commit(option, choose)
        else review = Review(option, now() + interval)
    }

    fun remaining(expected: Review) = (expected.readyAt - now()).coerceAtLeast(0L)

    fun confirm(item: PermissionItem, expected: Review, choose: (String) -> Unit) {
        if (owner === item && review === expected && remaining(expected) == 0L) commit(expected.option, choose)
    }

    private fun commit(option: PermissionOption, choose: (String) -> Unit) {
        owner = null
        review = null
        blockedUntil = now() + interval
        choose(option.id)
    }
}
