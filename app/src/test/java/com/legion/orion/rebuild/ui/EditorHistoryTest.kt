package com.legion.orion.rebuild.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class EditorHistoryTest {
    @Test fun matchCountReflectsWhatReplaceAllCanChange() {
        assertEquals(0, replacementCount("abc", ""))
        assertEquals(0, replacementCount("ab", "abc"))
        assertEquals(1, replacementCount("aaa", "aa"))
        assertEquals(2, replacementCount("🚀🚀!", "🚀"))
        assertEquals(50_000, replacementCount("abab".repeat(25_000), "ab"))
    }

    @Test fun editsRestoreTextAndSelectionAcrossUnicodeAndBranches() {
        val a = TextFieldValue("a🚀\nbar", TextRange(3, 1))
        val b = TextFieldValue("a🌍\nbar", TextRange(3))
        val h = EditorHistory()
        h.add(a, b)
        assertEquals(a, h.undo(b))
        assertEquals(b, h.redo(a))
        h.undo(b)
        h.add(a, TextFieldValue(""))
        assertFalse(h.canRedo)
        assertEquals(a, h.undo(TextFieldValue("")))
    }

    @Test fun boundedAcrossUndoAndRedoAndLargePastes() {
        val h = EditorHistory(4)
        val start = "a".repeat(512 * 1024)
        val values = (0..3).map { TextFieldValue(start + "z".repeat(it)) }
        values.zipWithNext().forEach { (a, b) -> h.add(a, b) }
        assertEquals(4, h.payloadBytes)
        assertEquals(values[2], h.undo(values[3]))
        assertEquals(values[1], h.undo(values[2]))
        assertNull(h.undo(values[1]))
        h.add(values[1], TextFieldValue("new"))
        assertEquals(0, h.payloadBytes)
        assertFalse(h.canRedo)
    }
}
