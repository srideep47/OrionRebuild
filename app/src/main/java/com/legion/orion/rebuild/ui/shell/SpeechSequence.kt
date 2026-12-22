package com.legion.orion.rebuild.ui.shell

/** Stream one bounded utterance at a time. A stale callback cannot advance the next one. */
internal class SpeechSequence(private val text: String, private val limit: Int = 800) {
    init { require(limit >= 2) }

    private var offset = 0
    private var nextId = 0
    var pending: String? = null
        private set

    fun next(): String? {
        check(pending == null)
        if (offset >= text.length) return null
        var end = offset + minOf(limit, text.length - offset)
        if (end < text.length) {
            val minimum = offset + limit / 2
            val boundary = (end - 1 downTo minimum).firstOrNull { text[it].isWhitespace() }
            if (boundary != null) end = boundary + 1
            else if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        }
        val part = text.substring(offset, end)
        offset = end
        pending = "orion-" + nextId++
        return part
    }

    fun complete(id: String?): Boolean {
        if (id == null || pending != id) return false
        pending = null
        return true
    }
}
