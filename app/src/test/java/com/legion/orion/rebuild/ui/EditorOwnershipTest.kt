package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import org.junit.Assert.*
import org.junit.Test

class EditorOwnershipTest {
    private val first = WorkspaceDocument("a.txt", "edit", "base")
    private val second = WorkspaceDocument("b.txt", "saved")
    private val state = ProjectState(openDocuments = listOf(first, second), document = second)

    @Test fun ownershipIncludesBackgroundTabsAndExcludesOtherProjectsAndClosedWindows() {
        val editor = ShellWindow("owner", WindowType.Editor, "project", "Editor")
        val windows = listOf(editor.copy(id = "closed", open = false), editor.copy(id = "other", projectId = "other"),
            editor.copy(id = "empty"), editor)
        val sessions = windows.associate { it.id to if (it.id == "empty") ProjectState() else state }
        assertSame(editor, editorOwner(windows, sessions, "project", "a.txt"))
        assertNull(editorOwner(windows, sessions, "project", "absent"))
        assertNull(editorOwner(windows.dropLast(1), sessions, "project", "a.txt"))
    }

    @Test fun savedTitleOnlyReservesAnUninitializedWindow() {
        val saved = ShellWindow("old", WindowType.Editor, "p", "Editor", ui = mapOf("document" to "a.txt"))
        val windows = listOf(saved.copy(id = "new", ui = emptyMap()), saved)
        assertSame(saved, savedEditorWindow(windows, emptyMap(), "p", "a.txt"))
        assertNull(savedEditorWindow(windows, mapOf("old" to ProjectState()), "p", "a.txt"))
        assertNull(savedEditorWindow(windows, emptyMap(), "p", "b.txt"))
    }

    @Test fun retestReusesOnlyThePairedEditorUnlessAnotherWindowOwnsTheSource() {
        val preview = ShellWindow("preview", WindowType.Preview, "p", "Demo", ui = mapOf("group" to "pair"))
        val editor = ShellWindow("source", WindowType.Editor, "p", "Editor",
            ui = mapOf("group" to "pair", DEMO_SOURCE to "revision"))
        val other = editor.copy(id = "other", ui = emptyMap())
        val windows = listOf(other, editor, preview)
        assertSame(editor, demoEditor(windows, emptyMap(), "p", preview))
        assertNull(demoEditor(windows, emptyMap(), "another", preview))
        assertNull(demoEditor(windows, emptyMap(), "p", null))
        val owner = ProjectState(openDocuments = listOf(WorkspaceDocument("index.html", "content")))
        assertSame(other, demoEditor(windows, mapOf("other" to owner), "p", preview))
    }

    @Test fun lateSaveDoesNotTouchReopenedBufferOrEarlierDiskRevision() {
        assertSame(state, state.finishEditorSave(WorkspaceDocument("a.txt", "other", "base")))
        assertSame(state, state.finishEditorSave(first.copy(savedText = "older")))
    }

    @Test fun typingDuringSaveKeepsNewerEditsAndActiveTab() {
        val updated = state.finishEditorSave(first.copy(text = "intermediate"))
        assertSame(second, updated.document)
        assertEquals(first.copy(savedText = "intermediate"), updated.openDocuments.first())
        assertTrue(updated.openDocuments.first().isDirty)
        val active = state.copy(document = first).finishEditorSave(first)
        assertSame(active.openDocuments.first(), active.document)
        assertFalse(active.document!!.isDirty)
    }
}
