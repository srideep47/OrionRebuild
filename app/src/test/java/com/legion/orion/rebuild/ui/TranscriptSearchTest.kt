package com.legion.orion.rebuild.ui

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TranscriptSearchTest {
    @Test fun matchesOnlySentTextAndKeepsStableKeys() = runBlocking {
        val items = listOf(UserMessage("queued", "blue", true), UserMessage("1", "BLUE\nblue"),
            AgentText("hidden", "blue", true), AgentText("2", "Blue", false), ChatNotice("3", "blue", false))
        val hits = findTranscriptHits(items, "blue")
        assertEquals(listOf("1", "2"), hits.map { it.key })
        assertEquals("BLUE blue", hits.first().preview())
        assertTrue(findTranscriptHits(items, " ").isEmpty())
    }

    @Test fun unicodePreviewDoesNotSplitPairs() = runBlocking {
        val star = "\uD83C\uDF1F"
        val text = star + "a".repeat(29) + "match" + "b".repeat(79) + star
        assertEquals(text, findTranscriptHits(listOf(UserMessage("x", text)), "match").single().preview())
    }

    @Test fun cancellationStopsTraversal() = runBlocking {
        var visited = 0
        val job = launch(start = CoroutineStart.LAZY) {
            val task = currentCoroutineContext().job
            val items = object : AbstractList<ChatItem>() {
                override val size = 10000
                override fun get(index: Int): ChatItem {
                    if (++visited == 5) task.cancel()
                    return UserMessage(index.toString(), "message")
                }
            }
            findTranscriptHits(items, "message")
        }
        job.start()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(visited in 5..6)
    }

    @Test fun liveMatchSurvivesAppendButNeverCrossesTurns() = runBlocking {
        fun frame(key: String, text: String) = listOf(AgentText(key, text, false))
        val hit = findTranscriptHits(frame("one", "a Beacon"), "beacon").single()
        assertTrue(hit.stillMatches(frame("one", "a Beacon and more"), "beacon"))
        assertFalse(hit.stillMatches(frame("one", "replaced"), "beacon"))
        assertFalse(hit.stillMatches(frame("two", "a Beacon"), "beacon"))
        assertFalse(hit.stillMatches(emptyList(), "beacon"))
    }
}
