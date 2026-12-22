package com.legion.orion.rebuild.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Keep a reference into the immutable message. Only visible rows need preview strings.
internal class TranscriptHit(
    val key: String, private val text: String, val offset: Int, private val index: Int,
) {
    fun stillMatches(messages: List<ChatItem>, needle: String): Boolean {
        val message = messages.getOrNull(index) ?: return false
        if (message.key != key) return false
        val current = message.messageText() ?: return false
        return current.regionMatches(offset, needle, 0, needle.length, ignoreCase = true)
    }

    fun preview(): String {
        var start = (offset - 30).coerceAtLeast(0)
        var end = offset + minOf(85, text.length - offset)
        if (start > 0 && text[start].isLowSurrogate()) start--
        if (end < text.length && text[end].isLowSurrogate()) end++
        return text.substring(start, end).replace('\n', ' ').replace('\r', ' ')
    }
}

internal suspend fun findTranscriptHits(messages: List<ChatItem>, needle: String): List<TranscriptHit> {
    if (needle.isBlank()) return emptyList()
    val context = currentCoroutineContext()
    val hits = ArrayList<TranscriptHit>()
    for ((index, message) in messages.withIndex()) {
        context.ensureActive()
        val text = message.messageText() ?: continue
        if (text.length < needle.length) continue
        val offset = text.indexOf(needle, ignoreCase = true)
        if (offset >= 0) hits.add(TranscriptHit(message.key, text, offset, index))
    }
    return hits
}
