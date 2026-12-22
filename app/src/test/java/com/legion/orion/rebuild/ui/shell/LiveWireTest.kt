package com.legion.orion.rebuild.ui.shell

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class LiveWireTest {
    @Test fun liveWarningTracksTheExactBudgetWithoutTruncatingSpeech() {
        val before = LiveDraft("x".repeat(7167))
        assertNull(before.warning)
        val warning = before.append("a")
        assertEquals("Review soon. 1024 left.", warning.warning)
        val near = warning.append("a".repeat(1022))
        assertEquals(2, near.remaining)
        val limit = near.append("\uD83D\uDE80")
        assertFalse(limit.full)
        assertEquals(0, limit.remaining)
        assertTrue(limit.warning!!.contains("Review before"))
        assertSame(limit, limit.append(""))
        val overflow = limit.append("a")
        assertTrue(overflow.full)
        assertEquals("", overflow.text)
        assertNull(overflow.warning)
        assertEquals(0, overflow.remaining)
        assertTrue(near.append("abc").full)
    }

    @Test fun clearRemovesTheWarningAndInvalidatesQueuedWords() {
        val input = LiveInput()
        input.capture("x".repeat(8000))!!()
        assertEquals(192, input.draft.remaining)
        val late = input.capture("late")!!
        input.clear()
        late()
        assertEquals(8192, input.draft.remaining)
        assertNull(input.draft.warning)
    }

    @Test fun originSurvivesDeliveryAndInterruptionButClearStartsWithTheNewChoice() {
        val first = DraftDestination("Claude", "chat", "", "")
        val second = first.copy(provider = "Codex", window = "other")
        val input = LiveInput(first)
        val delayed = input.capture("show desktop")!!
        delayed()
        assertEquals(first, input.draft.origin)
        val stale = input.capture("late")!!
        input.clear(second)
        stale()
        input.capture("next")!!()
        input.capture(" request")!!()
        val recovered = requireNotNull(input.finish(true))
        assertEquals(second, recovered.origin)
        assertEquals("next request", recovered.text)
        assertNull(input.draft.origin)
    }

    @Test fun firstLiveReviewAfterSwitchDoesNotRebindSpeechEvenWithAnEmptyEditor() {
        val old = DraftDestination("Claude", "chat", "", "")
        val now = old.copy(provider = "Codex")
        for (origin in listOf(old, null)) {
            val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf(""))
            val transcript = LiveDraft(" show desktop ", origin = origin)
            assertSame(VoiceDecision.Opened, drafts.reviewLive(transcript, now, null) { true })
            assertEquals("show desktop", drafts.current.value)
            assertEquals(origin, drafts.origin)
            assertTrue(drafts.needsReview(now))
            assertTrue(drafts.restorableText().isEmpty())
        }
    }

    @Test fun retainedConfirmationRechecksTheCurrentDestinationExactlyOnce() {
        val target = DraftDestination("Claude", "chat", "", "")
        val live = LiveDraft("private words", origin = target)
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("typed"))
        for (changed in listOf(target.copy(provider = "Codex"), target.copy(window = "another"))) {
            val retained = drafts.reviewLive(live, target, null) { error("premature") } as VoiceDecision.Choice
            assertSame(VoiceDecision.Changed, drafts.reviewLive(live, changed, retained) { error("moved") })
            assertSame(VoiceDecision.Changed, drafts.reviewLive(live, target, retained) { error("replayed") })
            assertEquals("typed", drafts.restorableText())
            assertFalse(drafts.hasOther)
        }
    }

    @Test fun liveConfirmationCannotApproveReplayedWordsWhitespaceOrOverflow() {
        val target = DraftDestination("Claude", "chat", "", "")
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf("typed"))
        val original = LiveDraft("test", origin = target)
        for (other in listOf(LiveDraft("test", origin = target), original.append(" "), original.append("x".repeat(8192)))) {
            val choice = drafts.reviewLive(original, target, null) { error("premature") } as VoiceDecision.Choice
            assertSame(VoiceDecision.Changed, drafts.reviewLive(other, target, choice) { error("stale") })
            assertSame(VoiceDecision.Changed, drafts.reviewLive(original, target, choice) { error("replay") })
        }
        assertEquals("typed", drafts.current.value)
        assertSame(VoiceDecision.Changed, drafts.reviewLive(LiveDraft("partial", true), target, null) { error("partial") })
    }

    @Test fun twoLiveEditorsKeepIndependentFailedWindowReceipts() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf(""))
        val first = DraftDestination("Claude", "one", "", "")
        val second = first.copy(window = "two")
        fun failSave(destination: DraftDestination) {
            assertTrue(drafts.tryStage(destination) { it.bind(destination)(false); true })
            assertEquals(destination, drafts.failedDestination)
        }
        assertSame(VoiceDecision.Opened, drafts.reviewLive(LiveDraft("one", origin = first), first, null) { true })
        failSave(first)
        val live = LiveDraft("two", origin = second)
        val choice = drafts.reviewLive(live, second, null) { false } as VoiceDecision.Choice
        assertSame(VoiceDecision.Opened, drafts.reviewLive(live, second, choice) { true })
        assertNull(drafts.failedDestination)
        failSave(second)
        drafts.switch()
        assertEquals(first, drafts.failedDestination)
        drafts.edit(drafts.current, "edited", first)
        drafts.switch()
        assertEquals(second, drafts.failedDestination)
        assertEquals("", drafts.restorableText())
    }

    @Test fun staleTranscriptionCannotCrossClearMuteOrReconnect() {
        val first = LiveInput()
        first.capture("Orbit")!!()
        val beforeMute = first.capture(" late")!!
        first.mute(true)
        assertNull(first.capture(" muted"))
        first.mute(false)
        beforeMute()
        assertEquals("Orbit", first.draft.text)
        val beforeClear = first.capture(" cleared")!!
        first.clear()
        beforeClear()
        assertEquals("", first.draft.text)
        first.capture("Review only")!!()
        val delayed = first.capture(" stale")!!
        val recovered = first.finish(true)
        assertEquals("Review only", recovered?.text)
        first.mute(false)
        delayed()
        assertNull(first.capture("after end"))
        assertEquals("", first.draft.text)
        assertNull(first.finish(true))
        val next = LiveInput()
        next.capture("Fresh")!!()
        delayed()
        assertEquals("Fresh", next.draft.text)
        assertNull(next.finish(false))
    }

    @Test fun emptyOrOverflowedSpeechCannotBeRecovered() {
        for (words in listOf(" ", "a".repeat(8193))) {
            val input = LiveInput()
            input.capture(words)!!()
            assertNull(input.finish(true))
        }
    }

    @Test fun draftAcceptsOnlyInputTranscriptionAndRejectsOverflow() {
        assertTrue(JSONObject(LiveWire.setup).getJSONObject("setup").has("inputAudioTranscription"))
        var draft = LiveDraft()
        fun receive(content: String) {
            LiveWire.parse("""{"serverContent":$content}""", {}, {}, {}, { draft = draft.append(it) })
        }
        receive("""{"outputTranscription":{"text":"delete"},"modelTurn":{"parts":[{"text":"stop"}]}}""")
        assertEquals("", draft.text)
        receive("""{"inputTranscription":{"text":"swap"}}""")
        receive("""{"inputTranscription":{"text":" panes"},"interrupted":true}""")
        assertEquals("swap panes", draft.text)
        draft = draft.append("x".repeat(8192)).append("stop")
        assertTrue(draft.full)
        assertEquals("", draft.text)
    }

    @Test fun setupAndMediaUseIndependentStreams() {
        val setup = JSONObject(LiveWire.setup).getJSONObject("setup")
        assertTrue(setup.getString("model").startsWith("models/"))
        assertEquals("AUDIO", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertFalse(LiveWire.endpoint.contains("?"))
        val data = byteArrayOf(0, 2, -1, 127)
        for (video in listOf(false, true)) {
            val input = JSONObject(LiveWire.media(video, data)).getJSONObject("realtimeInput")
            assertEquals(1, input.length())
            val blob = input.getJSONObject(if (video) "video" else "audio")
            assertEquals(if (video) "image/jpeg" else "audio/pcm;rate=16000", blob.getString("mimeType"))
            assertArrayEquals(data, Base64.getDecoder().decode(blob.getString("data")))
        }
    }

    @Test fun interruptionDropsAudioFromTheSameMessage() {
        val events = mutableListOf<String>()
        fun accept(text: String) = LiveWire.parse(text, { events += "ready" }, { events += "stop" },
            { events += it.joinToString() })
        accept("""{"setupComplete":{}}""")
        val turn = """{"parts":[{"text":"ignore"},{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}}]}"""
        accept("""{"serverContent":{"modelTurn":$turn}}""")
        accept("""{"serverContent":{"interrupted":true,"modelTurn":$turn}}""")
        accept("""{"serverContent":{"turnComplete":true}}""")
        assertEquals(listOf("ready", "1, 2", "stop"), events)
    }

    @Test fun malformedPcmAndProviderErrorsAreRejected() {
        for (payload in listOf("""{"error":{"message":"sensitive detail"}}""",
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AQ=="}}]}}}""")) {
            val error = runCatching { LiveWire.parse(payload, {}, {}, {}) }.exceptionOrNull()
            assertNotNull(error)
            assertFalse(error?.message.orEmpty().contains("sensitive detail"))
        }
    }

    @Test fun pcmBudgetCoversEveryPartBeforeFirstDelivery() {
        fun event(vararg chunks: String): String {
            val parts = chunks.joinToString(",") { """{"inlineData":{"mimeType":"audio/pcm","data":"$it"}}""" }
            return """{"serverContent":{"modelTurn":{"parts":[$parts]}}}"""
        }
        val bytes = ByteArray(MAX_LIVE_PCM_BYTES - 2) { it.toByte() }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        val packets = mutableListOf<ByteArray>()
        fun parse(input: String) = LiveWire.parse(input, {}, {}, { packets.add(it) })
        parse(event(encoded, "AQI"))
        assertArrayEquals(bytes, packets.first())
        assertArrayEquals(byteArrayOf(1, 2), packets.last())
        packets.clear()
        assertTrue(runCatching { parse(event("AQI=", encoded, "AQI=")) }.isFailure)
        assertTrue(runCatching { parse(event("A".repeat(MAX_LIVE_PCM_BYTES * 4 / 3 + 4))) }.isFailure)
        assertTrue(runCatching { parse(" ".repeat(LiveWire.MAX_MESSAGE_SIZE) + "{}") }.isFailure)
        assertTrue(packets.isEmpty())
    }

    @Test fun malformedTrailingChunkCannotPublishSetupSpeechOrAudio() {
        val bad = """{"setupComplete":{},"serverContent":{"inputTranscription":{"text":"fragment"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AQI="}},{"inlineData":{"mimeType":"audio/pcm","data":"!!!="}}]}}}"""
        var delivered = 0
        for (event in listOf(bad, """{"setupComplete":false}""",
            """{"setupComplete":{},"serverContent":{"inputTranscription":{"text":42}}}""",
            """{"setupComplete":{},"serverContent":{"modelTurn":{"parts":[false]}}}""")) {
            assertTrue(runCatching {
                LiveWire.parse(event, { delivered++ }, { delivered++ }, { delivered++ }, { delivered++ })
            }.isFailure)
            assertEquals(0, delivered)
        }
    }

    @Test fun utf8TextBudgetMatchesBinaryLimit() {
        val message = """{"serverContent":{"inputTranscription":{"text":"X"}}}"""
        val accepted = message.replace("X", "\u2605".repeat((LiveWire.MAX_MESSAGE_SIZE - message.length) / 3))
        var fragments = 0
        LiveWire.parse(accepted, {}, {}, {}, { fragments++ })
        assertThrows(Exception::class.java) {
            LiveWire.parse(accepted + "    ", {}, {}, {}, { fragments++ })
        }
        assertEquals(1, fragments)
    }
}
