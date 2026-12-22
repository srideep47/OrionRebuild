package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.workspace.Project
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDemoTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyExplicitDemoRequestsEnterReview() {
        assertEquals(DemoRequest.Create, demoRequest("Orion, create a demo project, run its tests and open the preview next to the editor."))
        assertEquals(DemoRequest.Resume, demoRequest("Please resume web demo!"))
        assertNull(demoRequest("Create a project"))
        assertNull(demoRequest("Run web demo and email it"))
        assertNull(demoRequest("Explain how to run web demo"))
    }

    @Test fun onlyTheTestedSnapshotCanBeLoaded() {
        val project = Project("fixture", "Fixture", temp.root.canonicalFile)
        val page = temp.newFile("index.html").apply { writeText("tested") }
        val tests = temp.newFile("tests.js").apply { writeText("suite") }
        val digest = demoDigest("tested")
        fun checkFiles() = readDemoSnapshot(project, digest, "suite")
        assertEquals(DemoSnapshot(DemoFiles.Passed, "tested"), checkFiles())
        tests.writeText("different")
        assertEquals(DemoSnapshot(DemoFiles.TestsChanged), checkFiles())
        page.writeText("new edition")
        assertEquals(DemoSnapshot(DemoFiles.Changed), checkFiles())
    }

    @Test fun draftStatusIncludesInactiveTabsOnlyInThisOpenProject() {
        val window = com.legion.orion.rebuild.shell.ShellWindow("editor",
            com.legion.orion.rebuild.shell.WindowType.Editor, "fixture", "Editor")
        val other = WorkspaceDocument("notes.txt", "notes")
        val changed = WorkspaceDocument("index.html", "edited", "saved")
        val session = ProjectState(document = other, openDocuments = listOf(changed, other))
        val sessions = mapOf(window.id to session)
        assertTrue(hasDemoEdits("fixture", listOf(window), sessions))
        assertFalse(hasDemoEdits("another", listOf(window), sessions))
        assertFalse(hasDemoEdits("fixture", listOf(window.copy(open = false)), sessions))
        val draft = WorkspaceDocument("tests.js", "tests", recovery = EditorRecovery("changes", false))
        assertTrue(hasDemoEdits("fixture", listOf(window), mapOf(window.id to session.copy(openDocuments = listOf(draft)))))
    }

    @Test fun onlyACompleteTestReplyPasses() {
        assertNull(demoTestError("\"passed\""))
        for (reply in listOf(null, "passed", "null", "\"initial\"", "\"increment\"", "\"repeat\"", "\"reset\""))
            assertNotNull(demoTestError(reply))
    }

    @Test fun previewMatchesExactSavedSourceAndRejectsOversizeInput() {
        val project = Project("fixture", "Fixture", temp.root.canonicalFile)
        val page = temp.newFile("index.html")
        page.writeText("before")
        val original = demoDigest(demoSource(project))
        page.writeText("after")
        assertNotEquals(original, demoDigest(demoSource(project)))
        page.writeText("x".repeat(262145))
        assertThrows(IllegalArgumentException::class.java) { demoSource(project) }
    }
}
