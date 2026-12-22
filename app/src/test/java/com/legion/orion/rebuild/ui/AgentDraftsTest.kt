package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.SecretBox
import javax.crypto.KeyGenerator
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentDraftsTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val files get() = DraftFiles(temp.root, SecretBox { key })

    @Test fun folderlessAssistantDraftIsVisibleBeforeSetupWithoutChangingTerminalMode() {
        val chat = ShellWindow("window", WindowType.Agent, null, "Claude",
            ui = mapOf(com.legion.orion.rebuild.shell.ASK_ORION to "1", "provider" to "Claude"))
        assertTrue(chat.showPendingDraft())
        assertFalse(chat.copy(ui = emptyMap()).showPendingDraft())
        assertFalse(chat.copy(ui = chat.ui + ("view" to "terminal")).showPendingDraft())
        assertFalse(chat.copy(type = WindowType.Files).showPendingDraft())
        assertTrue(chat.copy(projectId = "Orbit", ui = mapOf("view" to "chat")).showPendingDraft())
    }

    @Test fun existingConversationRequiresEmptyEditorAndBothDurableWrites() = runBlocking {
        val store = files
        val owner = AgentDrafts(this, store) { error(it) }
        val editor = owner.forWindow("conversation")
        withTimeout(5000) { while (!editor.loaded) delay(5) }
        editor.update("previous")
        editor.update("")
        assertTrue(editor.stageIfEmpty("next prompt"))
        assertFalse(editor.stageIfEmpty("second click"))
        assertTrue(editor.confirmStage("next prompt") {
            assertEquals("next prompt", store.read("conversation"))
        })
        val recovered = AgentDrafts(this, files) { error(it) }.forWindow("conversation")
        withTimeout(5000) { while (!recovered.loaded) delay(5) }
        assertFalse(recovered.stageIfEmpty("overwrite"))
        val visible by recovered
        assertEquals("next prompt", visible)
    }

    @Test fun existingStageRejectsFailedMetadataAndEditsDuringCheckpoint() = runBlocking {
        val owner = AgentDrafts(this, files) { error(it) }
        val editor = owner.forWindow("conversation")
        withTimeout(5000) { while (!editor.loaded) delay(5) }
        assertTrue(editor.stageIfEmpty("one"))
        assertFalse(editor.confirmStage("one") { error("metadata unavailable") })
        assertFalse(editor.stageIfEmpty("must not overwrite"))
        editor.update("")
        assertTrue(editor.stageIfEmpty("two"))
        assertFalse(editor.confirmStage("two") { editor.update("edited") })
        val visible by editor
        assertEquals("edited", visible)
    }

    @Test fun newProjectStageRequiresRecoverableTextAndWindow() = runBlocking {
        val store = files
        val window = "project-window"
        val session = customSessionKey(window, "https://a.invalid", "model", "orbit")
        val editor = AgentDrafts(this, store) { error(it) }.forWindow(window, session)
        val prompt = "local only"
        var checkpoints = 0
        assertTrue(editor.stageNew(prompt) {
            assertEquals(prompt, store.read(window + '\u0000' + session))
            checkpoints++
        })
        assertFalse(editor.stageNew("duplicate") { fail() })
        assertEquals(1, checkpoints)
        val restarted = AgentDrafts(this, files) { error(it) }
        val restored = restarted.forWindow(window, session)
        val other = restarted.forWindow(window, customSessionKey(window, "https://b.invalid", "model", "orbit"))
        withTimeout(5000) { while (!restored.loaded || !other.loaded) delay(5) }
        val saved by restored
        val isolated by other
        assertEquals(prompt, saved)
        assertEquals("", isolated)
    }

    @Test fun stagingRejectsFailedEncryptionAndFailedWorkspaceCommit() = runBlocking {
        val broken = DraftFiles(temp.root, SecretBox { error("locked") })
        val editor = AgentDrafts(this, broken) {}.forWindow("locked")
        assertFalse(editor.stageNew("keep me") { fail("No metadata checkpoint on write failure") })
        assertEquals(DraftSaveIssue.WriteFailed, editor.saveIssue)
        val visible by editor
        assertEquals("keep me", visible)
        val other = AgentDrafts(this, files) { error(it) }.forWindow("new")
        assertFalse(other.stageNew("keep me too") { error("workspace unavailable") })
        assertEquals("keep me too", files.read("new"))
    }

    @Test fun editDuringProjectCheckpointInvalidatesReceipt() = runBlocking {
        val editor = AgentDrafts(this, files) { error(it) }.forWindow("new")
        assertFalse(editor.stageNew("original") { editor.update("newer input") })
        val visible by editor
        assertEquals("newer input", visible)
    }

    @Test fun onlyAbsentRecordsAreEmptyAndInvalidSizesNeverReachDecryption() {
        val store = files
        assertEquals("", store.read("new"))
        store.write("new", "saved")
        val file = temp.root.walk().single { it.extension == "draft" }
        val reader = DraftFiles(temp.root, SecretBox { fail("Unexpected decrypt"); key })
        for (length in listOf(0L, 2_000_001L)) {
            java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            assertThrows(IllegalStateException::class.java) { reader.read("new") }
        }
        store.write("new", "")
        assertEquals("", reader.read("new"))
    }

    @Test fun onlyExactInterruptedCopiesCanBeConsolidatedAndStaleReviewsFail() = runBlocking {
        val store = files
        val drafts = AgentDrafts(this, store) { error(it) }
        val id = "chat\u0000scope"
        val saved = "$id\u0000interrupted:turn"
        listOf(id, saved, "chat").forEach { store.write(it, "copy") }
        val source = drafts.interrupted("chat", "scope", "turn")
        val editor = drafts.forWindow("chat", "scope")
        val intake = drafts.forWindow("chat")
        val other = drafts.forWindow("chat", "different-model")
        withTimeout(3000) { while (listOf(source, editor, intake, other).any { !it.loaded }) delay(5) }
        assertFalse(editor.reviewFrom(intake).allowed)
        other.update("copy")
        assertFalse(other.reviewFrom(source).allowed)
        val stale = editor.reviewFrom(source)
        assertTrue(stale.duplicate)
        editor.update("copy ")
        assertFalse(editor.reviewFrom(source).allowed)
        editor.update("copy")
        assertFalse(stale.confirm())
        assertTrue(editor.reviewFrom(source).confirm())
        withTimeout(3000) { while (store.read(saved).isNotEmpty()) delay(5) }
        assertEquals("copy", store.read(id))
        assertEquals("copy", store.read("chat"))
    }

    @Test fun inlineCheckpointDoesNotConsumeTheFullChatDraft() = runBlocking {
        val drafts = AgentDrafts(this, files) { error(it) }
        val editor = drafts.forWindow("w", "scope")
        withTimeout(3000) { while (!editor.loaded) delay(5) }
        editor.update("unfinished in full chat")
        editor.checkpointInline("turn", "sent from Ask Orion")
        val source = drafts.interrupted("w", "scope", "turn")
        withTimeout(3000) { while (!source.loaded) delay(5) }
        val text by editor
        assertEquals("unfinished in full chat", text)
        assertEquals("sent from Ask Orion", editor.reviewFrom(source).preview)
        assertFalse(editor.reviewFrom(source).allowed)
        editor.retire("turn")
    }

    @Test fun interruptedTurnCannotOverwriteLaterTypingOrMoveAcrossProjects() = runBlocking {
        val drafts = AgentDrafts(this, files) { error(it) }
        val editor = drafts.forWindow("w", "scope")
        val other = drafts.forWindow("w", "other")
        withTimeout(3000) { while (!editor.loaded || !other.loaded) delay(5) }
        editor.update(" original ")
        val saving = async(start = CoroutineStart.UNDISPATCHED) { editor.checkpoint("turn", "original") }
        editor.update("later")
        saving.await()
        val source = drafts.interrupted("w", "scope", "turn")
        withTimeout(3000) { while (!source.loaded) delay(5) }
        val text by editor
        assertEquals("later", text)
        assertEquals(" original ", editor.reviewFrom(source).preview)
        assertFalse(editor.reviewFrom(source).confirm())
        assertEquals("", other.reviewFrom(source).preview)
        assertFalse(other.reviewFrom(source).confirm())
        editor.retire("turn")
        assertEquals("", files.read("w\u0000scope\u0000interrupted:turn"))
    }

    @Test fun ciphertextIsWindowBoundAndPruningKeepsOpenDrafts() {
        files.write("one", "private draft")
        val path = temp.root.walk().first { it.extension == "draft" }
        assertFalse(path.readText().contains("private draft"))
        files.write("two", "other")
        path.copyTo(temp.root.walk().first { it.extension == "draft" && it != path }, overwrite = true)
        assertThrows(java.security.GeneralSecurityException::class.java) { files.read("two") }
        files.prune(setOf("one"))
        assertEquals("private draft", files.read("one"))
        assertEquals("", files.read("two"))
    }

    @Test fun stagingWaitsForLoadAndKeepsUnsentText() = runBlocking {
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            val destination = drafts.forWindow("assistant")
            assertFalse(destination.stageIfEmpty("too early"))
            withTimeout(5000) { while (!destination.loaded) delay(10) }
            assertTrue(destination.stageIfEmpty("first request"))
            assertFalse(destination.stageIfEmpty("second request"))
        }
        assertEquals("first request", files.read("assistant"))
    }

    @Test fun explicitTransferDoesNotOverwriteAnExistingDraft() = runBlocking {
        files.write("one", "staged")
        files.write("one\u0000existing", "keep me")
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            val source = drafts.forWindow("one")
            val existing = drafts.forWindow("one", "existing")
            val target = drafts.forWindow("one", "target")
            withTimeout(2000) { while (!source.loaded || !target.loaded || !existing.loaded) delay(5) }
            assertFalse(existing.reviewFrom(source).confirm())
            assertTrue(target.reviewFrom(source).confirm())
        }
        assertEquals("keep me", files.read("one\u0000existing"))
        assertEquals("staged", files.read("one\u0000target"))
        assertEquals("", files.read("one"))
    }

    @Test fun reviewRejectsReplacedSourcesAndEditedOrClosedEditors() = runBlocking {
        files.write("a", "original")
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            val source = drafts.forWindow("a")
            val target = drafts.forWindow("a", "one")
            val unrelated = drafts.forWindow("b", "one")
            withTimeout(2000) { while (!source.loaded || !target.loaded || !unrelated.loaded) delay(5) }
            assertEquals("", unrelated.reviewFrom(source).preview)
            assertFalse(unrelated.reviewFrom(source).confirm())
            val old = target.reviewFrom(source)
            source.update("edited")
            source.update("original")
            assertFalse(old.confirm())
            val changed = target.reviewFrom(source)
            target.update("typed")
            target.update("")
            assertFalse(changed.confirm())
            val stale = target.reviewFrom(source)
            drafts.retain(emptySet(), emptySet())
            assertFalse(stale.confirm())
        }
    }

    @Test fun transferClaimsOneWorkspaceAndPreservesNewSourceText() = runBlocking {
        files.write("a", "request")
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            val source = drafts.forWindow("a")
            val project = drafts.forWindow("a", "project")
            val chat = drafts.forWindow("a", "chat")
            withTimeout(2000) { while (!source.loaded || !project.loaded || !chat.loaded) delay(5) }
            val review = project.reviewFrom(source)
            val competing = chat.reviewFrom(source)
            assertTrue(review.confirm())
            assertFalse(review.confirm())
            assertFalse(competing.confirm())
            assertFalse(project.stageIfEmpty("race"))
            source.update("new request")
            source.flushPending()
        }
        assertEquals("request", files.read("a\u0000project"))
        assertEquals("new request", files.read("a"))
        assertEquals("", files.read("a\u0000chat"))
    }

    @Test fun failedCopyKeepsSourceAndReleasesDestination() = runBlocking {
        files.write("a", "keep")
        var fail = false
        val storage = DraftFiles(temp.root, SecretBox { if (fail) error("simulated failure") else key })
        var warnings = 0
        coroutineScope {
            val drafts = AgentDrafts(this, storage) { warnings++ }
            val source = drafts.forWindow("a")
            val target = drafts.forWindow("a", "chat")
            withTimeout(2000) { while (!source.loaded || !target.loaded) delay(5) }
            fail = true
            assertTrue(target.reviewFrom(source).confirm())
            withTimeout(2000) { while (source.transferring) delay(5) }
            assertTrue(target.canStage)
            assertTrue(target.reviewFrom(source).allowed)
        }
        assertEquals(1, warnings)
        assertEquals("keep", files.read("a"))
        assertEquals("", files.read("a\u0000chat"))
    }

    @Test fun chatOnlyKeyMatchesExistingStorageAndIsSeparateFromEveryProject() {
        val chat = customSessionKey("window", "endpoint", "model", null)
        val old = listOf("window", "endpoint", "model", "").joinToString("\u0000")
        assertEquals("custom-" + java.util.UUID.nameUUIDFromBytes(old.toByteArray()), chat)
        assertEquals(5, setOf(chat, customSessionKey("window", "endpoint", "model", "project"),
            customSessionKey("other", "endpoint", "model", null),
            customSessionKey("window", "other", "model", null),
            customSessionKey("window", "endpoint", "other", null)).size)
    }

    @Test fun retryAndSuggestionCannotReplaceRestoredOrPendingEdits() = runBlocking {
        val session = customSessionKey("window", "endpoint", "model", null)
        val key = "window\u0000$session"
        files.write(key, "unsent editor")
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            val draft = drafts.forWindow("window", session)
            assertFalse(draft.stageIfEmpty("suggestion before load"))
            withTimeout(2000) { while (!draft.loaded) delay(5) }
            assertFalse(draft.stageIfEmpty("failed retry"))
            val text by draft
            assertEquals("unsent editor", text)
            draft.update("changed")
            assertFalse(draft.stageIfEmpty("stale suggestion"))
            draft.flushPending()
        }
        assertEquals("changed", files.read(key))
    }

    @Test fun scopedDraftsSurviveOnlyWhileTheirWindowIsOpen() = runBlocking {
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            drafts.forWindow("one", "projectA").update("first")
            drafts.forWindow("one", "projectB").update("second")
            drafts.forWindow("one").update("unassigned")
            drafts.forWindow("two", "projectA").update("another window")
        }
        files.prune(setOf("one"))
        assertEquals("first", files.read("one\u0000projectA"))
        assertEquals("second", files.read("one\u0000projectB"))
        assertEquals("unassigned", files.read("one"))
        assertEquals("", files.read("two\u0000projectA"))
        files.prune(emptySet())
        assertEquals("", files.read("one\u0000projectA"))
    }

    @Test fun immediateCloseKeepsLatestScopedAndWindowDraftUntilArchiveExpiry() = runBlocking {
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            drafts.retain(setOf("assistant"), emptySet())
            drafts.forWindow("assistant").update("first")
            drafts.forWindow("assistant").update("last")
            drafts.forWindow("assistant", "project").update("scoped")
            drafts.retain(emptySet(), setOf("assistant"))
        }
        assertEquals("last", files.read("assistant"))
        assertEquals("scoped", files.read("assistant\u0000project"))
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            drafts.retain(emptySet(), emptySet())
        }
        assertEquals("", files.read("assistant"))
        assertEquals("", files.read("assistant\u0000project"))
    }

    @Test fun lateLoadCannotReplaceNewTypingAndSendClearsCheckpoint() = runBlocking {
        files.write("one", "old")
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            var text by drafts.forWindow("one")
            text = "new"
            text = "newest"
            assertEquals("newest", text)
        }
        assertEquals("newest", files.read("one"))
        coroutineScope {
            val drafts = AgentDrafts(this, files) { error(it) }
            var text by drafts.forWindow("one")
            withTimeout(2000) { while (text.isEmpty()) delay(5) }
            assertEquals("newest", text)
            text = ""
        }
        assertEquals("", files.read("one"))
    }

    @Test fun failedWritePreservesOlderCiphertextAndRetrySavesOnlyCurrentEdits() = runBlocking {
        files.write("w", "saved")
        val file = temp.root.walk().single { it.extension == "draft" }
        val before = file.readBytes()
        val fail = java.util.concurrent.atomic.AtomicBoolean(false)
        val storage = DraftFiles(temp.root, SecretBox { if (fail.get()) error("simulated") else key })
        var warnings = 0
        val drafts = AgentDrafts(this, storage) { warnings++ }
        val editor = drafts.forWindow("w")
        withTimeout(3000) { while (!editor.loaded) delay(5) }
        val visible by editor
        fail.set(true)
        editor.update("new")
        editor.flushPending()
        withTimeout(3000) { while (editor.saveIssue == null) delay(5) }
        assertEquals(DraftSaveIssue.WriteFailed, editor.saveIssue)
        assertEquals("new", visible)
        assertArrayEquals(before, file.readBytes())
        assertEquals("saved", files.read("w"))
        fail.set(false)
        editor.retrySave()
        editor.retrySave()
        withTimeout(3000) { while (editor.saveIssue != null) delay(5) }
        assertEquals("new", files.read("w"))
        assertEquals(1, warnings)
        editor.update("newer")
        editor.retrySave()
        editor.flushPending()
        withTimeout(3000) { while (files.read("w") != "newer") delay(5) }
    }

    @Test fun oversizeDraftRetainsExactTextAndCannotMoveUntilShortened() = runBlocking {
        files.write("w", "previous")
        val drafts = AgentDrafts(this, files) { error(it) }
        val source = drafts.forWindow("w")
        val target = drafts.forWindow("w", "scope")
        withTimeout(3000) { while (!source.loaded || !target.loaded) delay(5) }
        val text by source
        val exact = "a".repeat(MAX_AGENT_DRAFT_UNITS - 2) + "🚀"
        source.update("x" + exact)
        assertEquals(DraftSaveIssue.TooLarge, source.saveIssue)
        assertFalse(target.reviewFrom(source).confirm())
        assertFalse(target.stageIfEmpty(text))
        assertEquals("x" + exact, text)
        assertEquals("previous", files.read("w"))
        source.update(exact)
        assertNull(source.saveIssue)
        assertTrue(target.reviewFrom(source).confirm())
        withTimeout(5000) { while (source.transferring || files.read("w").isNotEmpty()) delay(5) }
        assertEquals(exact, files.read("w\u0000scope"))
    }

    @Test fun failedClearBlocksStagingAndCanBeRetriedWithoutRestoringStaleText() = runBlocking {
        files.write("w", "prior")
        val record = temp.root.walk().single { it.extension == "draft" }
        val parked = temp.root.resolve("parked")
        val drafts = AgentDrafts(this, files) {}
        val editor = drafts.forWindow("w")
        withTimeout(3000) { while (!editor.loaded) delay(5) }
        // Force deleteIfExists to fail on a non-empty directory inside this test's temp root.
        java.nio.file.Files.move(record.toPath(), parked.toPath())
        assertTrue(record.mkdir())
        record.resolve("blocker").writeText("synthetic")
        editor.update("")
        withTimeout(3000) { while (editor.saveIssue == null) delay(5) }
        assertEquals(DraftSaveIssue.ClearFailed, editor.saveIssue)
        assertFalse(editor.stageIfEmpty("new"))
        java.nio.file.Files.move(record.toPath(), temp.root.resolve("obstruction").toPath())
        java.nio.file.Files.move(parked.toPath(), record.toPath())
        assertEquals("prior", files.read("w"))
        editor.retrySave()
        withTimeout(3000) { while (!editor.canStage) delay(5) }
        assertEquals("", files.read("w"))
    }

    @Test fun unreadableRecordSurvivesEarlyEditsAndRepeatedRetryUntilReviewed() = runBlocking {
        files.write("w", "previous")
        val blocked = java.util.concurrent.atomic.AtomicBoolean(true)
        val storage = DraftFiles(temp.root, SecretBox { if (blocked.get()) error("locked") else key })
        val editor = AgentDrafts(this, storage) {}.forWindow("w")
        val visible by editor
        editor.update("new")
        withTimeout(3000) { while (!editor.readFailed) delay(5) }
        editor.retryRead()
        withTimeout(3000) { while (!editor.readFailed) delay(5) }
        assertFalse(editor.loaded)
        assertFalse(editor.stageIfEmpty("incoming"))
        assertEquals("previous", files.read("w"))
        blocked.set(false)
        editor.retryRead()
        editor.retryRead()
        withTimeout(3000) { while (editor.recovered == null) delay(5) }
        val stale = requireNotNull(editor.reviewRecovery())
        assertEquals("new", visible)
        assertEquals("previous", stale.saved)
        editor.update("later")
        editor.update("new")
        assertFalse(stale.resolve(true))
        val current = requireNotNull(editor.reviewRecovery())
        assertTrue(current.resolve(false))
        assertFalse(current.resolve(true))
        // Join this runBlocking scope's save before opening the file. Repeated external
        // reads during replacement can contend with the writer on Windows.
        val saves = coroutineContext.job.children.toList()
        withTimeout(3000) { saves.joinAll() }
        assertNull(editor.saveIssue)
        assertEquals("new", files.read("w"))
        assertTrue(editor.loaded)
    }

    @Test fun retryCanKeepTheOriginalWithoutRewritingCiphertext() = runBlocking {
        for (id in listOf("untouched", "conflict")) {
            files.write(id, "original")
            val fail = java.util.concurrent.atomic.AtomicBoolean(true)
            val editor = AgentDrafts(this, DraftFiles(temp.root, SecretBox {
                if (fail.getAndSet(false)) error("locked") else key
            })) {}.forWindow(id)
            val before = temp.root.walk().filter { it.extension == "draft" }.associateWith { it.readBytes() }
            withTimeout(3000) { while (!editor.readFailed) delay(5) }
            if (id == "conflict") editor.update("temporary")
            editor.retryRead()
            withTimeout(3000) { while (!editor.loaded && editor.recovered == null) delay(5) }
            if (id == "conflict") assertTrue(requireNotNull(editor.reviewRecovery()).resolve(true))
            val visible by editor
            assertEquals("original", visible)
            assertTrue(editor.loaded)
            before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        }
    }

    @Test fun attachmentsFollowTheWindowButNeverCrossBindingsOrRestart() = runBlocking {
        val owner = ShellWindow("one", WindowType.Agent, "project", "Codex", ui = mapOf("view" to "chat"))
        val drafts = AgentDrafts(this, files) { error(it) }
        val scope = drafts.forWindow(owner.id).attachments
        val selection = scope.forChat(owner, Agent.Codex, temp.root)
        selection.value = listOf("files/report.txt")
        val terminal = owner.copy(ui = mapOf("view" to "terminal", "min" to "1"))
        assertSame(selection, scope.forChat(terminal, Agent.Codex, temp.root))
        assertTrue(scope.forChat(owner.copy(projectId = "two"), Agent.Codex, temp.root).value.isEmpty())
        assertTrue(scope.forChat(owner.copy(ui = mapOf("agentBuild" to "source")), Agent.Codex, temp.root).value.isEmpty())
        assertTrue(scope.forChat(owner, Agent.Claude, temp.root).value.isEmpty())
        assertTrue(scope.forChat(owner, Agent.Codex, temp.newFolder()).value.isEmpty())
        assertTrue(drafts.forWindow("two").attachments.forChat(owner, Agent.Codex, temp.root).value.isEmpty())
        assertTrue(AgentDrafts(this, files) { error(it) }.forWindow(owner.id)
            .attachments.forChat(owner, Agent.Codex, temp.root).value.isEmpty())
        assertEquals(listOf("files/report.txt"), selection.value)
    }

    @Test fun missingReferencesNeverAttachAnUnrelatedFileOrSendAPartialSet() {
        val other = temp.newFile("photo.png")
        val note = temp.newFile("note.txt")
        val requested = mutableListOf<String>()
        val files = attachmentFiles(listOf("note.txt", "missing/photo.png")) {
            requested += it
            temp.root.resolve(it)
        }
        assertNull(files)
        assertEquals(listOf("note.txt", "missing/photo.png"), requested)
        assertEquals(listOf(note, other), attachmentFiles(listOf("note.txt", "photo.png")) { temp.root.resolve(it) })
        for (path in listOf("../photo.png", "/photo.png", "a/../photo.png", "x\ny", "")) {
            assertNull(attachmentFiles(listOf(path)) { error("invalid path reached resolver") })
        }
    }

    @Test fun encryptedQueueIsBoundToItsExactOwnerAndCanBeDismissed() = runBlocking {
        val window = ShellWindow("one", WindowType.Agent, "project", "Codex")
        val id = queueIdentity(window, Agent.Codex, "/orbit", "session")
        val store = files
        val queue = AgentDrafts(this, store) { error(it) }.queue(id)
        val client = Any()
        val pending = UserMessage("key", "Orbit revised", true)
        queue.update(client, listOf(pending.copy(text = "old")))
        queue.update(client, listOf(pending))
        withTimeout(3000) { while ("Orbit revised" !in store.read(id)) delay(5) }
        assertTrue(temp.root.walk().filter { it.isFile }.none { "Orbit" in it.readText() })
        for (other in listOf(
            queueIdentity(window.copy(id = "two"), Agent.Codex, "/orbit", "session"),
            queueIdentity(window.copy(projectId = "else"), Agent.Codex, "/orbit", "session"),
            queueIdentity(window.copy(ui = mapOf("agentBuild" to "alt")), Agent.Codex, "/orbit", "session"),
            queueIdentity(window, Agent.Grok, "/orbit", "session"),
            queueIdentity(window, Agent.Codex, "/other", "session"),
            queueIdentity(window, Agent.Codex, "/orbit", "other")
        )) assertEquals("", store.read(other))
        val next = AgentDrafts(this, store) { error(it) }.queue(id)
        withTimeout(3000) { while (next.recovered.isEmpty()) delay(5) }
        next.dismiss(pending)
        val restored = next.recovered.single()
        assertEquals(pending.text, restored.text)
        next.dismiss(restored)
        withTimeout(3000) { while (store.read(id).isNotEmpty()) delay(5) }
    }

    @Test fun stopDuringWriteClearsOnlyTheNewQueue() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val snapshots = mutableListOf<String>()
        val queue = QueueCheckpoint(this, "one", { """["prior"]""" }, {
            started.complete(Unit)
            release.await()
            snapshots.add(it)
        }) { error(it) }
        val client = Any()
        queue.update(client, listOf(UserMessage("key", "new", true)))
        withTimeout(3000) { started.await() }
        queue.update(client, emptyList())
        release.complete(Unit)
        withTimeout(3000) { while (snapshots.size < 2) delay(5) }
        assertEquals("""["prior"]""", snapshots.last())
    }

    @Test fun streamingObserverSkipsHistoryAndRejectsStaleOwners() = runBlocking {
        var reads = 0
        val history = object : AbstractList<ChatItem>() {
            override val size = 10000
            override fun get(index: Int): ChatItem {
                reads++
                return UserMessage(index.toString(), "sent")
            }
        }
        val writes = mutableListOf<String>()
        val queue = QueueCheckpoint(this, "session", { "" }, { writes.add(it) }) { error(it) }
        var current = true
        val observer = QueueObserver(null, { current }, { it == "session" }, { queue })
        val message = UserMessage("queued", "first", true)
        val frame = AgentChatState(Agent.Codex).withQueued(message).copy(items = history)
        observer.observe(null, frame)
        assertNull(observer.backup)
        repeat(1000) { observer.observe("session", frame.copy(model = it.toString())) }
        assertEquals(0, reads)
        withTimeout(3000) { while (writes.isEmpty()) delay(5) }
        observer.observe("other", frame.copy(waitingText = emptyList()))
        assertNull(observer.backup)
        current = false
        observer.observe("session", frame.copy(waitingText = emptyList()))
        assertEquals(listOf("""["first"]"""), writes)
    }

    @Test fun retryBackupUsesLatestWaitingTextAndNeverSends() = runBlocking {
        var attempts = 0
        var saved = ""
        val queue = QueueCheckpoint(this, "session", { "" }, {
            attempts++
            if (attempts == 2) saved = it
            attempts == 2
        }) {}
        val observer = QueueObserver("session", { true }, { error("already bound") }, { queue })
        val msg = UserMessage("k", "waiting", true)
        val frame = AgentChatState(Agent.Grok).withQueued(msg)
        observer.observe("session", frame)
        withTimeout(3000) { while (!queue.writeFailed) delay(5) }
        queue.retryWrite()
        withTimeout(3000) { while (saved.isEmpty()) delay(5) }
        assertEquals("""["waiting"]""", saved)
        assertFalse(queue.writeFailed)
        assertTrue(frame.startTurn(msg).waitingText.isEmpty())
        assertTrue(frame.clearWaiting().waitingText.isEmpty())
    }
}
