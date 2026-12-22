package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.SecretBox
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class EditorCheckpointsTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val files get() = EditorCheckpointFiles(temp.root, SecretBox { key })
    private val id = EditorKey("project", "/work/test", "some/private.txt")

    @Test fun diskChangeAndEmptyEditsSurviveRestart() {
        files.write(id, "before", "")
        assertEquals(EditorRecovery("", false), files.read(id, "before"))
        assertEquals(EditorRecovery("", true), files.read(id, "other"))
        files.write(id, "before", "after")
        assertNull(files.read(id, "after"))
        assertNull(files.read(id, "before"))
    }

    @Test fun encryptedRecordsBindProjectRootAndRelativePath() {
        val secret = "synthetic unsaved text"
        files.write(id, "base", secret)
        val file = temp.root.walk().single { it.extension == "edit" }
        assertFalse(file.name.contains("private"))
        assertFalse(file.readText().contains(secret))
        for (other in listOf(id.copy(projectId = "x"), id.copy(root = "/other"), id.copy(path = "other"))) {
            assertNull(files.read(other, "base"))
        }
        val other = id.copy(projectId = "another")
        files.write(other, "base", "second")
        val swapped = temp.root.walk().single { it.extension == "edit" && it != file }
        file.copyTo(swapped, overwrite = true)
        assertThrows(java.security.GeneralSecurityException::class.java) { files.read(other, "base") }
        assertEquals(EditorRecovery(secret, false), files.read(id, "base"))
    }

    @Test fun noSilentEvictionOrTruncationAtCapacity() {
        repeat(24) { files.write(id.copy(path = "$it"), "base", "draft") }
        assertThrows(IllegalStateException::class.java) { files.write(id, "base", "overflow") }
        assertThrows(IllegalArgumentException::class.java) { files.write(id, "base", "x".repeat(1_048_577)) }
        val first = id.copy(path = "0")
        files.write(first, "base", "updated")
        assertEquals("updated", files.read(first, "base")!!.text)
        files.clear(first)
        files.write(id, "base", "new")
        assertEquals("new", files.read(id, "base")!!.text)
    }

    @Test fun backgroundRecoveryIsLimitedToTheCurrentProjectAndKnownFiles() = runBlocking {
        val project = com.legion.orion.rebuild.workspace.Project("project", "QA", temp.root)
        val first = EditorKey(project, "one")
        files.write(first, "disk", "pending")
        files.write(EditorKey(project, "three"), "disk", "pending")
        coroutineScope {
            val recovery = EditorCheckpoints(this, files) { error(it) }
            assertEquals(listOf("one"), recovery.withDrafts(project, listOf("two", "one", "one")))
            assertEquals(emptyList<String>(), recovery.withDrafts(project.copy(id = "other"), listOf("one")))
        }
    }

    @Test fun recoveryCopiesAreUniqueSiblingsAndNeverReplaceTheOriginal() {
        val original = temp.newFile("document.kt").apply { writeText("external") }
        val first = writeRecoveredCopy(original, "edited")
        val second = writeRecoveredCopy(original, "")
        assertNotEquals(first, second)
        assertEquals("edited", temp.root.resolve(first).readText())
        assertEquals("", temp.root.resolve(second).readText())
        assertEquals("external", original.readText())
        assertThrows(IllegalArgumentException::class.java) {
            writeRecoveredCopy(temp.root.resolve("missing"), "draft")
        }
        assertEquals(3, temp.root.listFiles()!!.size)
    }

    @Test fun unreadableDraftSurvivesEditsAndCanBeRetried() = runBlocking {
        files.write(id, "saved", "unsaved")
        val record = temp.root.walk().single { it.extension == "edit" }
        val original = record.readBytes()
        var locked = true
        val store = EditorCheckpointFiles(temp.root, SecretBox { check(!locked); key })
        coroutineScope {
            val recovery = EditorCheckpoints(this, store) { error(it) }
            val blocked = recovery.read(id, "saved")
            assertEquals(EditorRecovery(null, true), blocked)
            recovery.update(id, WorkspaceDocument(id.path, "saved", "saved", recovery = blocked))
            assertArrayEquals(original, record.readBytes())
            locked = false
            assertEquals(EditorRecovery("unsaved", false), recovery.read(id, "saved"))
            record.writeText("corrupt")
            assertEquals(EditorRecovery(null, true), recovery.read(id, "saved"))
            assertEquals("corrupt", record.readText())
            recovery.update(id, null)
            assertNull(recovery.read(id, "saved"))
        }
    }

    @Test fun discardWaitsForDeletionAndReportsFailureWithoutRemovingData() = runBlocking {
        val warnings = mutableListOf<String>()
        files.write(id, "base", "pending")
        val record = temp.root.walk().single { it.extension == "edit" }
        coroutineScope {
            val recovery = EditorCheckpoints(this, files) { warnings.add(it) }
            recovery.update(id, WorkspaceDocument(id.path, "new", "base"))
            assertTrue(recovery.discard(id))
            assertNull(recovery.read(id, "base"))
            assertTrue(record.mkdir())
            val child = record.resolve("protected").apply { writeText("untouched") }
            assertFalse(recovery.discard(id))
            assertEquals("untouched", child.readText())
            assertEquals(1, warnings.size)
        }
    }

    @Test fun rapidChangesFlushOnlyLatestAndSaveClearsIt() = runBlocking {
        coroutineScope {
            val recovery = EditorCheckpoints(this, files) { error(it) }
            val doc = WorkspaceDocument(id.path, "a", "base")
            repeat(10) { recovery.update(id, doc.copy(text = "edit $it")) }
            recovery.flush()
            assertEquals(EditorRecovery("edit 9", false), recovery.read(id, "base"))
            recovery.update(id, doc.copy(text = "base"))
            assertNull(recovery.read(id, "base"))
            recovery.update(id, doc)
            recovery.update(id, null)
            assertNull(recovery.read(id, "base"))
        }
    }
}
