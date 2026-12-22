package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.ProjectState
import com.legion.orion.rebuild.ui.WorkspaceDocument
import org.junit.Assert.*
import org.junit.Test

class EditorCloseGuardTest {
    private val editor = ShellWindow("e", WindowType.Editor, "project", "Editor",
        ui = mapOf("group" to "pair", "mode" to "left"))
    private val files = ShellWindow("f", WindowType.Files, "project", "Files",
        ui = mapOf("group" to "pair", "mode" to "right"))
    private val state = ShellState(windows = listOf(files, editor), activeId = files.id)
    private val clean = WorkspaceDocument("one.txt", "one")
    private val dirty = WorkspaceDocument("two.txt", "two", "old")
    private val session = ProjectState(openDocuments = listOf(clean, dirty), document = clean)

    @Test fun batchChecksHiddenTabsOnlyInRequestedWindows() {
        val sessions = mapOf(editor.id to session)
        assertTrue(state.unsavedEditors(setOf(files.id), sessions).isEmpty())
        val blocked = state.unsavedEditors(setOf(files.id, editor.id), sessions)
        assertEquals(UnsavedEditor(editor, "two.txt", 1), blocked.single())
        assertEquals("pair", state.activeWindow!!.ui["group"])
    }

    @Test fun countsActiveDocumentOnceAndPrefersItsPath() {
        val active = clean.copy(text = "changed")
        val both = session.copy(document = active, openDocuments = listOf(dirty, active))
        val result = state.unsavedEditors(setOf(editor.id), mapOf(editor.id to both))
        assertEquals(UnsavedEditor(editor, "one.txt", 2), result.single())
    }

    @Test fun rechecksAtCommitAndKeepsUnrelatedSplits() {
        val ids = setOf(editor.id)
        assertTrue(state.unsavedEditors(ids, emptyMap()).isEmpty())
        assertTrue(state.unsavedEditors(ids, mapOf(editor.id to session)).isNotEmpty())
        val saved = session.copy(openDocuments = listOf(clean, dirty.copy(savedText = dirty.text)))
        assertTrue(state.unsavedEditors(ids, mapOf(editor.id to saved)).isEmpty())
        val other = files.copy(id = "o", ui = mapOf("group" to "other"))
        val closed = state.copy(windows = state.windows + other).closeWindows(ids)
        assertEquals("max", closed.activeWindow!!.ui["mode"])
        assertEquals("", closed.activeWindow!!.ui["group"])
        assertEquals(other, closed.windows.last())
        assertTrue(closed.unsavedEditors(ids, mapOf(editor.id to session)).isEmpty())
    }
}
