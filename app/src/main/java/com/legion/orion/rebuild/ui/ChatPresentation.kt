package com.legion.orion.rebuild.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlin.time.TimeSource

private const val CHAT_FRAME_MS = 33L

/** Limits continuous text redraws while immediately forwarding approval, setting and turn transitions. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun StateFlow<AgentChatState>.presentationFrames(): Flow<AgentChatState> = flow {
    coroutineScope {
        val updates = Channel<AgentChatState>(Channel.CONFLATED)
        val producer = launch { collect { updates.trySend(it) } }
        try {
            var shown = updates.receive()
            var pending: AgentChatState? = null
            var frameTime = TimeSource.Monotonic.markNow()
            emit(shown)
            while (true) {
                val next = if (pending == null) updates.receive() else {
                    val remaining = CHAT_FRAME_MS - frameTime.elapsedNow().inWholeMilliseconds
                    if (remaining > 0) select {
                        updates.onReceive { it }
                        onTimeout(remaining) { null }
                    } else null
                }
                if (next != null && shown.isStreamingTextUpdate(next) &&
                    frameTime.elapsedNow().inWholeMilliseconds < CHAT_FRAME_MS) {
                    pending = next
                    continue
                }
                shown = next ?: checkNotNull(pending)
                pending = null
                frameTime = TimeSource.Monotonic.markNow()
                emit(shown)
            }
        } finally {
            producer.cancel()
            updates.cancel()
        }
    }
}

internal fun AgentChatState.isStreamingTextUpdate(next: AgentChatState): Boolean {
    if (!working || items.size != next.items.size || copy(items = next.items) != next) return false
    return items.indices.all { index ->
        val before = items[index]
        val after = next.items[index]
        before === after || (before is AgentText && after is AgentText && before.key == after.key && before.thought == after.thought)
    }
}

/** A lazy list can see both slices without copying the completed transcript on every reply delta. */
internal fun <T> chatSlices(completed: List<T>, current: List<T>): List<T> = when {
    completed.isEmpty() -> current
    current.isEmpty() -> completed
    else -> object : AbstractList<T>() {
        override val size: Int get() = completed.size + current.size
        override fun get(index: Int): T = if (index < completed.size) completed[index] else current[index - completed.size]
    }
}

internal class ChatTranscriptSlice(source: List<ChatItem>, showActivity: Boolean, showThinking: Boolean) {
    val approvals = ArrayList<PermissionItem>()
    val messages = ArrayList<ChatItem>(source.size)
    var latestError: ChatNotice? = null
        private set
    var firstPrompt: String? = null
        private set
    var hasReply = false
        private set
    var editCount = 0
        private set
    var added = 0
        private set
    var removed = 0
        private set

    init {
        for (item in source) {
            val visible = when (item) {
                is PermissionItem -> {
                    if (item.chosen == null) approvals += item
                    item.chosen != null
                }
                is UserMessage -> {
                    if (firstPrompt == null && !item.queued) firstPrompt = item.text.lineSequence().firstOrNull()?.take(120)
                    true
                }
                is AgentText -> {
                    if (!item.thought) hasReply = true
                    !item.thought || (showActivity && showThinking)
                }
                is ToolItem -> {
                    if (item.kind == "edit" || item.added > 0 || item.removed > 0) {
                        editCount++
                        added += item.added
                        removed += item.removed
                    }
                    showActivity
                }
                is PlanItem -> showActivity
                is ChatNotice -> {
                    if (item.error) latestError = item
                    true
                }
            }
            if (visible) messages += item
        }
    }
}
