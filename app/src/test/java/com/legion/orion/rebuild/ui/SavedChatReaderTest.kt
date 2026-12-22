package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedChatReaderTest {
    private val items = listOf(UserMessage("a", "First Orbit"), AgentText("b", "Orbit hidden", true),
        UserMessage("c", "Orbit queued", true), ChatNotice("d", "Orbit warning", true),
        AgentText("e", "Final ORBIT", false))

    @Test fun searchIsCaseInsensitiveAndPreservesOrder() {
        assertEquals(listOf("a", "e"), items.savedMessages("orbit").map { it.key })
        assertEquals(listOf("e"), items.savedMessages("final").map { it.key })
    }

    @Test fun clearingSearchKeepsNonMessagesHidden() {
        assertEquals(listOf("a", "e"), items.savedMessages("").map { it.key })
        assertEquals(emptyList<ChatItem>(), items.savedMessages("hidden"))
    }
}
