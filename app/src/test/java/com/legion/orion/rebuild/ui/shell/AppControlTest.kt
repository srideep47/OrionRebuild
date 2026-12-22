package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.runtime.AssistantGuide
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppControlTest {
    @Test fun `quotes keep words together and apostrophes inside words stay`() {
        assertEquals(listOf("session.start", "codex", "My Shop", "Fix Tom's build"),
            AppControl.words("session.start codex \"My Shop\" \"Fix Tom's build\""))
        assertEquals(listOf("tap", "New session"), AppControl.words("  tap   'New session' "))
        assertEquals(emptyList<String>(), AppControl.words("  "))
    }

    @Test fun `the last argument takes the rest of a spoken sentence`() {
        val (command, args) = AppControl.parse(AppControl.words("session.start codex Shop fix the failing tests"))
        assertEquals("session.start", command.name)
        assertEquals(listOf("codex", "Shop", "fix the failing tests"), args)
        assertEquals(listOf("New session"), AppControl.parse(listOf("tap", "New", "session")).second)
    }

    @Test fun `wrong commands say how to use them`() {
        assertThrows(IllegalArgumentException::class.java) { AppControl.parse(listOf("approve", "abc")) }
        val short = assertThrows(IllegalArgumentException::class.java) { AppControl.parse(listOf("split", "one")) }
        assertEquals("Use: split WINDOW WINDOW", short.message)
        assertThrows(IllegalArgumentException::class.java) { AppControl.parse(listOf("home", "now")) }
        assertThrows(IllegalArgumentException::class.java) { AppControl.parse(listOf("tap", " ")) }
    }

    @Test fun `every command is listed once and explains itself`() {
        assertEquals(AppControl.commands.size, AppControl.commands.map { it.name }.toSet().size)
        assertTrue(AppControl.commands.all { it.about.isNotBlank() && it.most >= it.least && (it.most == 0) == it.use.isEmpty() })
    }

    @Test fun `voice can send app and web commands`() {
        assertNotNull(DeskRequest.decode(JSONObject().put("action", "app").put("text", "status")))
        assertNotNull(DeskRequest.decode(JSONObject().put("action", "web").put("text", "open https://example.com")))
        assertNull(DeskRequest.decode(JSONObject().put("action", "app").put("text", "")))
        assertNull(DeskRequest.decode(JSONObject().put("action", "app").put("text", "status").put("project", "x")))
    }

    @Test fun `the guide replaces only its own part`() {
        val begin = "<!-- orion:assistant:begin (managed by Orion; edits here are replaced) -->"
        val end = "<!-- orion:assistant:end -->"
        assertEquals("mine\n\nNEW\n", AssistantGuide.merge("mine", "NEW"))
        assertEquals("a\nNEW\nb", AssistantGuide.merge("a\n$begin\nold\n$end\nb", "NEW"))
        assertEquals("NEW\n", AssistantGuide.merge("", "NEW"))
    }
}
