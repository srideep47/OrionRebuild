package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.*
import org.junit.Test
import com.legion.orion.rebuild.shell.*

class AssistantDraftsTest {
    private val target = DraftDestination("Codex", "project-a", "", "")
    private val typed = mutableStateOf("typed")
    private val pair = AssistantDrafts(typed)
    private var opens = 0
    private fun review(text: String = "voice", choice: VoiceDecision.Choice? = null, dest: DraftDestination = target) =
        pair.review(text, dest, choice) { opens++; true }

    @Test fun searchOpensAsAnUnsentDraftAndCannotReplaceOne() {
        pair.offerSearch("overwrite", target)
        assertEquals("typed", typed.value)
        pair.edit(typed, "", target)
        pair.offerSearch("show desktop", target)
        assertEquals("show desktop", typed.value)
        assertEquals(target, pair.origin)
        pair.offerSearch("new", target.copy(provider = "Grok"))
        assertEquals("show desktop", typed.value)
        assertEquals(target, pair.origin)
        assertFalse(pair.staging)
    }

    @Test fun searchLeavesTheVoiceEditorAndOriginalDraftAlone() {
        val choice = review() as VoiceDecision.Choice
        review(choice = choice)
        pair.edit(pair.current, "", target)
        pair.offerSearch("new", target)
        assertTrue(pair.voiceDraft)
        assertEquals("", pair.current.value)
        pair.switch()
        assertEquals("typed", pair.current.value)
    }

    @Test fun dictationKeepsItsStartingDestinationWhenAnotherDesktopChangesProvider() {
        pair.edit(typed, "", target)
        val receive = pair.beginDictation(typed, target)
        val changed = target.copy(provider = "Claude", window = "new-chat")
        receive("show desktop")
        assertEquals(target, pair.origin)
        assertTrue(pair.needsReview(changed))
        assertEquals("", pair.restorableText())
        val request = DestinationReview(typed.value, typed.value, pair.origin, changed, false, command = true)
        assertTrue(request.current(typed.value, changed))
        assertFalse(request.current(typed.value, target))
        assertFalse(request.current("jobs", changed))
    }

    @Test fun dictationMixedWithTypingFromAnotherChatRequiresReviewForBoth() {
        pair.edit(typed, "", target)
        val receive = pair.beginDictation(typed, target)
        val changed = target.copy(window = "other")
        pair.edit(typed, "show", changed)
        receive("desktop")
        assertEquals("show desktop", typed.value)
        assertTrue(pair.needsReview(changed))
        assertTrue(pair.needsReview(target))
        assertEquals("", pair.restorableText())
    }

    @Test fun lateSpeechCannotLandInAnotherEditor() {
        val receive = pair.beginDictation(typed, target)
        assertSame(VoiceDecision.Opened, review(choice = review() as VoiceDecision.Choice))
        receive("jobs")
        assertEquals("voice", pair.current.value)
        assertEquals("typed", typed.value)
    }

    @Test fun confirmationIsBoundToOneEditorAndOneReview() {
        val old = review() as VoiceDecision.Choice
        val another = AssistantDrafts(mutableStateOf("typed"))
        assertSame(VoiceDecision.Changed, another.review("voice", target, old) { error("wrong editor") })
        pair.edit(typed, "changed", target)
        pair.edit(typed, "typed", target)
        assertSame(VoiceDecision.Changed, review(choice = old))
        val stale = review() as VoiceDecision.Choice
        review()
        assertSame(VoiceDecision.Changed, review(choice = stale))
        val build = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Changed, review(choice = build, dest = target.copy(agentBuild = "source")))
        assertSame(VoiceDecision.Changed, review(choice = build))
        assertEquals(0, opens)
        assertEquals("typed", typed.value)
    }

    @Test fun cancelledOrBlockedChoiceDoesNotChangeTheComposer() {
        val choice = review() as VoiceDecision.Choice
        assertSame(typed, pair.current)
        assertEquals(0, opens)
        assertSame(VoiceDecision.Busy, pair.review("voice", target, choice) { false })
        assertSame(typed, pair.current)
        assertFalse(pair.hasOther)
    }

    @Test fun staleTextOrSelectionRequiresNewReview() {
        for (dest in listOf(target.copy(provider = "Claude"), target.copy(window = "another"),
            target.copy(model = "new"), target.copy(endpoint = "changed"))) {
            assertSame(VoiceDecision.Changed, review(choice = review() as VoiceDecision.Choice, dest = dest))
        }
        assertSame(VoiceDecision.Changed, review("changed words", review() as VoiceDecision.Choice))
        val choice = review() as VoiceDecision.Choice
        typed.value = "edited"
        assertSame(VoiceDecision.Changed, review(choice = choice))
        assertEquals(0, opens)
        assertSame(typed, pair.current)
    }

    @Test fun keepBothSwitchEditAndClearAreIndependent() {
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        val spoken = pair.current
        assertEquals("voice", spoken.value)
        assertEquals("typed", typed.value)
        assertSame(VoiceDecision.Full, review("third"))
        pair.switch()
        assertSame(typed, pair.current)
        typed.value = "edited"
        pair.switch()
        assertSame(spoken, pair.current)
        spoken.value = ""
        pair.switch()
        assertEquals("edited", pair.current.value)
        assertFalse(pair.hasOther)
        assertEquals(1, opens)
    }

    @Test fun editingAndSwitchingKeepIndependentOrigins() {
        typed.value = ""
        pair.edit(typed, "request", target)
        val another = target.copy(provider = "Claude", window = "other", project = "new")
        pair.edit(typed, "edited", another)
        assertEquals(target, pair.origin)
        val choice = review(dest = another) as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice, dest = another))
        assertTrue(pair.voiceDraft)
        assertEquals(another, pair.origin)
        pair.edit(typed, "late", another)
        pair.switch()
        assertFalse(pair.voiceDraft)
        assertEquals("edited", pair.current.value)
        assertEquals(target, pair.origin)
        pair.edit(typed, "", target)
        assertNull(pair.origin)
        pair.edit(typed, "replacement", another)
        assertEquals(another, pair.origin)
        pair.switch()
        assertEquals(another, pair.origin)
    }

    @Test fun reviewChecksProjectWindowProviderAndExactDraftBeforeUse() {
        val review = DestinationReview("  prompt", "prompt", null, target, true)
        assertTrue(review.current("  prompt", target))
        assertFalse(review.current("prompt", target))
        for (change in listOf(target.copy(project = "different"), target.copy(window = "different"),
            target.copy(provider = "Claude"), target.copy(model = "other"), target.copy(endpoint = "elsewhere"))) {
            assertFalse(review.current("  prompt", change))
        }
        val noChat = target.copy(window = null)
        assertFalse(DestinationReview("x", "x", target, noChat, true).current("x", noChat))
        assertTrue(DestinationReview("x", "x", target, noChat, false).current("x", noChat))
    }

    @Test fun destinationLabelNeverIncludesEndpoint() {
        val destination = DraftDestination("Orion", null, "sample", "sensitive")
        val label = destination.label(com.legion.orion.rebuild.shell.ShellState(), emptyList(), false)
        assertTrue(label.contains("sample"))
        assertFalse(label.contains("sensitive"))
    }

    @Test fun sameModelReplacementRequiresFreshVoiceAndTypedReviews() {
        val old = DraftDestination("Orion", "chat", "model", "local", connectionRevision = 7)
        val fresh = old.copy(connectionRevision = 8)
        val choice = review(dest = old) as VoiceDecision.Choice
        assertSame(VoiceDecision.Changed, review(choice = choice, dest = fresh))
        assertEquals(0, opens)
        assertEquals("typed", pair.current.value)
        val request = DestinationReview("typed", "typed", old, old, true)
        assertFalse(request.current("typed", fresh))
        assertTrue(DestinationReview("typed", "typed", old, fresh, true).current("typed", fresh))
    }

    @Test fun speechNeverWritesIntoSavedTextSlot() {
        typed.value = ""
        assertSame(VoiceDecision.Opened, review())
        assertEquals("", typed.value)
        pair.current.value = ""
        pair.resetEmpty()
        assertSame(typed, pair.current)
    }

    @Test fun typingBeforeDialogFocusKeepsSpacesAndRejectsControlKeysAndStaleEditors() {
        typed.value = ""
        for (code in listOf(-1, 0, 10, 13, 27, 127, 0xD800, 0x110000)) {
            assertFalse(pair.typeDuringOpen(typed, code) { target })
        }
        assertNull(pair.origin)
        for (letter in "show pending reviews") {
            assertTrue(pair.typeDuringOpen(typed, letter.code) { target })
        }
        assertEquals(target, pair.origin)
        assertEquals("show pending reviews", typed.value)
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        assertFalse(pair.typeDuringOpen(typed, 'x'.code) { target })
        assertEquals("voice", pair.current.value)
    }

    @Test fun fastTypingReplacesTheSelectionAndEachDraftKeepsItsOwnCaret() {
        pair.cursor.range = androidx.compose.ui.text.TextRange(4, 1)
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        assertNull(pair.cursor.range)
        pair.cursor.range = androidx.compose.ui.text.TextRange(2)
        pair.switch()
        for (c in "woo") assertTrue(pair.typeDuringOpen(typed, c.code) { target })
        assertEquals("twood", typed.value)
        assertEquals(4, pair.cursor.range!!.start)
        pair.switch()
        assertEquals("voice", pair.current.value)
        assertEquals(2, pair.cursor.range!!.start)
        pair.edit(pair.current, "", target)
        assertNull(pair.cursor.range)
        pair.switch()
        assertEquals(4, pair.cursor.range!!.start)
    }

    @Test fun earlyKeysInvalidateAnAlreadyMountedEditorUntilItCatchesUp() {
        val mounted = pair.openingRevision
        assertFalse(pair.typeDuringOpen(typed, 0) { target })
        assertEquals(mounted, pair.openingRevision)
        for (key in "delta") {
            assertTrue(pair.typeDuringOpen(typed, key.code) { target })
            assertNotEquals(mounted, pair.openingRevision)
        }
        assertEquals(mounted + 5, pair.openingRevision)
        assertEquals("typeddelta", typed.value)
        pair.edit(typed, "normal edit", target)
        assertEquals(mounted + 5, pair.openingRevision)
    }

    @Test fun dictationNeverSavesAPartialCommandOrOverwritesAnotherDraft() {
        pair.appendDictation(typed, "  ", target)
        assertEquals("typed", pair.restorableText())
        pair.appendDictation(typed, " now", target)
        assertEquals("typed now", typed.value)
        assertTrue(pair.temporary)
        pair.edit(typed, "typed now please", target)
        assertEquals("", pair.restorableText())
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        pair.appendDictation(typed, "late", target)
        assertEquals("voice", pair.current.value)
        pair.switch()
        assertEquals("typed now please", typed.value)
        assertTrue(pair.temporary)
        assertTrue(pair.needsReview(target))
        pair.edit(typed, "", target)
        pair.edit(typed, "fresh", target)
        assertFalse(pair.temporary)
        assertFalse(pair.needsReview(target))
        assertEquals("fresh", pair.restorableText())
    }

    @Test fun restoredTextCannotAcquireANewDestinationByEditingOrSwitching() {
        pair.edit(typed, "typed again", target)
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        pair.appendDictation(pair.current, "later", target)
        assertEquals("typed again", pair.restorableText())
        pair.switch()
        for (dest in listOf(target, target.copy(provider = "Claude"), target.copy(project = "other"),
            target.copy(endpoint = "new"), target.copy(connectionRevision = 22))) {
            assertTrue(pair.needsReview(dest))
        }
    }

    @Test fun oversizedTextNeverRestoresAsAPartialInstruction() {
        val exact = "a".repeat(MAX_RESTORE_UNITS - 2) + "🚀"
        pair.edit(typed, exact, target)
        assertEquals(exact, pair.restorableText())
        val over = "b" + exact
        pair.edit(typed, over, target)
        assertTrue(pair.oversizedTypedDraft)
        assertEquals("", pair.restorableText())
        assertEquals(over, typed.value)
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        assertEquals("", pair.restorableText())
        pair.switch()
        assertEquals(over, pair.current.value)
        pair.edit(typed, exact, target)
        assertEquals(exact, pair.restorableText())
        pair.appendDictation(typed, "temporary", target)
        assertFalse(pair.oversizedTypedDraft)
        assertEquals("", pair.restorableText())
    }

    @Test fun reviewTracksArchivedAndReplacedChatButIgnoresPresentation() {
        val chat = ShellWindow("a", WindowType.Agent, null, "Orbit",
            ui = mapOf(ASK_ORION to "1", "provider" to "Codex", "view" to "chat", "jobId" to "1"))
        fun dest(w: ShellWindow) = target.copy(window = w.id, route = w.chatRoute)
        val review = DestinationReview("typed", "typed", target, dest(chat), true)
        fun current(w: ShellWindow) = review.current("typed", dest(w))
        assertTrue(current(chat.copy(title = "New title", scroll = 9, ui = chat.ui + ("min" to "1"))))
        assertFalse(current(chat.closedAssistant(123)))
        assertFalse(current(chat.copy(ui = chat.ui + ("jobId" to "2"))))
        assertFalse(current(chat.copy(ui = chat.ui + ("view" to "terminal"))))
        assertFalse(current(chat.copy(id = "b")))
        val archived = dest(chat.closedAssistant(123))
        val command = DestinationReview("typed", "typed", target, archived, false, command = true)
        assertFalse(command.current("typed", dest(chat.closedAssistant(456))))
        assertFalse(command.current("typed", dest(chat)))
    }

    @Test fun closingChatInvalidatesVoiceChoiceAndKeepsTypedDraft() {
        val old = target.copy(route = ChatRoute(true, null, "chat", null))
        val choice = review(dest = old) as VoiceDecision.Choice
        assertSame(VoiceDecision.Changed, review(choice = choice,
            dest = old.copy(route = ChatRoute(false, 1, "chat", null))))
        assertEquals("typed", pair.current.value)
        assertEquals(0, opens)
    }

    @Test fun providerReplacementInvalidatesBothReviewAndVoiceTransfer() {
        val choice = review() as VoiceDecision.Choice
        val newer = target.copy(bindingRevision = 1)
        assertFalse(DestinationReview("typed", "typed", target, target, true).current("typed", newer))
        assertSame(VoiceDecision.Changed, review(choice = choice, dest = newer))
        assertEquals(0, opens)
        assertEquals("typed", pair.current.value)
    }

    @Test fun changedAfterSaveKeepsTheRightEditorAndDistinguishesAnUnconfirmedWrite() {
        val choice = review() as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, review(choice = choice))
        lateinit var receipt: StageReceipt
        assertTrue(pair.tryStage(target) { receipt = it.bind(target); true })
        receipt.finish(StageResult.Changed)
        assertTrue(pair.savedBeforeChange)
        assertFalse(pair.unconfirmed)
        assertEquals("voice", pair.current.value)
        pair.switch()
        assertFalse(pair.savedBeforeChange)
        assertEquals("typed", pair.current.value)
        pair.switch()
        assertTrue(pair.savedBeforeChange)
        pair.edit(pair.current, "corrected", target)
        receipt(true)
        assertEquals("corrected", pair.current.value)
        assertNull(pair.failedDestination)
    }
}
