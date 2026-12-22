package com.legion.orion.rebuild.ui

import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*

private data class ReplyViewport(
    val last: Int, val size: Int, val scrolling: Boolean, val more: Boolean, val follow: Boolean,
)

@Composable
internal fun rememberTimelineFollow(list: LazyListState, hasContent: Boolean, enabled: Boolean = true): TimelineFollow {
    val follow = remember(list, enabled, hasContent) { TimelineFollow(list, enabled) }
    LaunchedEffect(follow) {
        if (hasContent) follow.observe()
    }
    return follow
}

internal class TimelineFollow(private val list: LazyListState, private val enabled: Boolean) {
    private var tracking by mutableStateOf(enabled)
    private var seeking by mutableStateOf(false)
    private var gliding = false
    val canJump get() = !tracking && list.canScrollForward

    // A one-time jump also works with auto-follow switched off.
    fun latest() { tracking = true }

    /** The next message was just sent: follow it, and travel there instead of cutting to it. */
    fun sent() { tracking = true; gliding = list.layoutInfo.totalItemsCount > 0 }

    suspend fun reveal(index: Int) {
        seeking = true
        tracking = false
        try {
            list.scrollToItem(index)
        } finally {
            seeking = false
        }
    }

    suspend fun observe() {
        // Measure the end of the last row, not its index. One streamed reply can span many screens.
        // requestScrollToItem remeasures without creating a user scroll or an animation per token.
        snapshotFlow {
            if (seeking) return@snapshotFlow null
            val layout = list.layoutInfo
            val last = layout.totalItemsCount - 1
            val row = layout.visibleItemsInfo.lastOrNull()
            val target = if (row?.index == last) row.size else 0
            ReplyViewport(last, target, list.isScrollInProgress, list.canScrollForward, tracking)
        }.collect { view ->
            if (view == null) return@collect
            if (gliding && view.more && !view.scrolling) {
                gliding = false
                seeking = true
                try {
                    list.animateScrollToItem(view.last, view.size)
                } catch (stopped: kotlinx.coroutines.CancellationException) {
                    // A finger on the list ends the glide. Only leaving the chat ends following.
                    kotlin.coroutines.coroutineContext.ensureActive()
                } finally {
                    seeking = false
                }
                return@collect
            }
            when {
                view.scrolling -> tracking = enabled && !view.more
                !view.more -> tracking = enabled
                view.follow && view.last >= 0 -> list.requestScrollToItem(view.last, view.size)
            }
        }
    }
}
