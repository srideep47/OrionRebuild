package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBrowserTest {
    @Test fun `buttons that act for the user need a yes on real sites`() {
        listOf("Buy now", "Send", "Post", "Delete repository", "Place order", "I agree", "Authorize app", "Sign up", "Merge pull request")
            .forEach { assertTrue(it, BrowserRules.needsYes("example.com", it)) }
        listOf("Next", "Search", "Blog posts", "Read more", "Sender list", "Open menu", "")
            .forEach { assertFalse(it, BrowserRules.needsYes("example.com", it)) }
    }

    @Test fun `local development pages are free to use`() {
        assertFalse(BrowserRules.needsYes("localhost", "Delete all"))
        assertTrue(BrowserRules.mayType("127.0.0.1", secret = true))
        assertFalse(BrowserRules.mayType("localhost.example.com", secret = true))
        assertFalse(BrowserRules.mayType("example.com", secret = true))
        assertTrue(BrowserRules.mayType("example.com", secret = false))
    }

    @Test fun `text and names cannot leave their quotes in a page script`() {
        val script = PageScript.type("localhost:1", 3, "Name\");alert(1)//", "a\"b\n</script>", enter = true)
        assertTrue(script.contains("Name\\\");alert(1)//"))
        assertTrue(script.contains("a\\\"b\\n"))
        assertTrue(script.contains("location.host!==\"localhost:1\""))
    }

    @Test fun `address bar searches words and opens addresses`() {
        assertEquals("https://duckduckgo.com/?q=kotlin+flow", PreviewPolicy.open("kotlin flow"))
        assertEquals("https://duckduckgo.com/?q=weather", PreviewPolicy.open("weather"))
        assertEquals("https://github.com/a", PreviewPolicy.open("github.com/a"))
        assertEquals("http://localhost:5173", PreviewPolicy.open("localhost:5173"))
        assertEquals(null, PreviewPolicy.open("  "))
        assertEquals(null, PreviewPolicy.open("http://example.com"))
        assertEquals("github.com", siteName("https://www.github.com/a?b"))
        assertEquals("localhost:5173", siteName("http://localhost:5173/x"))
    }

    /** Writes the page scripts for a check in a real browser when a folder is given. */
    @Test fun `export page scripts`() {
        val folder = System.getenv("ORION_PAGE_SCRIPTS") ?: return
        val host = "localhost:8899"
        mapOf("read" to PageScript.read(host, 0, 200), "elsewhere" to PageScript.read("example.com", 0, 200),
            "probe3" to PageScript.probe(host, 3), "type1" to PageScript.type(host, 1, "Your name", "Ada \"L\"", false),
            "enter1" to PageScript.type(host, 1, "Your name", "Go", true), "select" to PageScript.type(host, 4, "Colour", "green", false),
            "badselect" to PageScript.type(host, 4, "Colour", "pink", false), "click" to PageScript.click(host, 3, "Save"),
            "stale" to PageScript.click(host, 3, "Other"), "contains" to PageScript.contains(host, "HELLO there"),
            "scroll" to PageScript.scroll(host, 1), "js" to PageScript.evaluate(host, "1+1"), "badjs" to PageScript.evaluate(host, "nope()"))
            .forEach { (name, code) -> java.io.File(folder, "$name.js").writeText(code) }
    }
}
