package com.legion.orion.rebuild.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** Keep changed spans only. The undo and redo stacks share one UTF-16 payload budget. */
internal class EditorHistory(private val maxBytes: Int = 4 * 1024 * 1024, private val maxEdits: Int = 200) {
    private data class Edit(
        val offset: Int, val removed: String, val inserted: String,
        val before: TextRange, val after: TextRange,
    ) {
        val bytes get() = 2 * (removed.length + inserted.length)
    }

    private val undo = ArrayDeque<Edit>()
    private val redo = ArrayDeque<Edit>()
    val canRedo get() = redo.isNotEmpty()
    var payloadBytes = 0
        private set

    fun clear() {
        undo.clear()
        redo.clear()
        payloadBytes = 0
    }

    fun add(before: TextFieldValue, after: TextFieldValue) {
        val a = before.text
        val b = after.text
        if (a == b) return
        val common = minOf(a.length, b.length)
        var start = 0
        while (start < common && a[start] == b[start]) start++
        var suffix = 0
        while (suffix < common - start && a[a.lastIndex - suffix] == b[b.lastIndex - suffix]) suffix++
        for (edit in redo) payloadBytes -= edit.bytes
        redo.clear()
        val edit = Edit(start, a.substring(start, a.length - suffix), b.substring(start, b.length - suffix),
            before.selection, after.selection)
        payloadBytes += edit.bytes
        undo.addLast(edit)
        while (undo.size > maxEdits || payloadBytes > maxBytes) payloadBytes -= undo.removeFirst().bytes
    }

    fun undo(value: TextFieldValue): TextFieldValue? {
        val edit = undo.removeLastOrNull() ?: return null
        redo.addLast(edit)
        return TextFieldValue(value.text.replaceRange(edit.offset, edit.offset + edit.inserted.length, edit.removed), edit.before)
    }

    fun redo(value: TextFieldValue): TextFieldValue? {
        val edit = redo.removeLastOrNull() ?: return null
        undo.addLast(edit)
        return TextFieldValue(value.text.replaceRange(edit.offset, edit.offset + edit.removed.length, edit.inserted), edit.after)
    }
}
