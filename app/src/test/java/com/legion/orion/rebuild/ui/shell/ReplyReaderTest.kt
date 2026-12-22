package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.ui.*
import org.junit.Assert.*
import org.junit.Test

class ReplyReaderTest {
    @Test fun selectsOnlyPublicAnswerTextInTheLatestTurn() {
        val items = listOf(UserMessage("u", "question"), AgentText("a", "answer", false),
            ToolItem("tool", "command", "shell", "done", output = "output"),
            AgentText("t", "thought", true), ChatNotice("n", "notice", false))
        assertEquals("answer", latestReply(items))
        assertEquals("answer", latestReply(items + UserMessage("q", "queued", true)))
        assertNull(latestReply(items + UserMessage("next", "not answered")))
        assertNull(latestReply(items.filterNot { it.key == "a" }))
        assertNull(latestReply(emptyList()))
    }

    @Test fun longUtterancesStayBoundedAndPreserveSurrogatePairs() {
        val source = "A phrase and a newline\n" + ("abc\uD83D\uDE80xyz".repeat(1200))
        val parts = SpeechSequence(source, 23)
        val joined = StringBuilder()
        var previous: String? = null
        while (true) {
            val part = parts.next() ?: break
            assertTrue(part.length in 1..23)
            assertFalse(part.last().isHighSurrogate())
            assertFalse(part.first().isLowSurrogate())
            assertFalse(parts.complete(previous))
            previous = parts.pending
            assertTrue(parts.complete(previous))
            assertFalse(parts.complete(previous))
            joined.append(part)
        }
        assertEquals(source, joined.toString())
    }
}
