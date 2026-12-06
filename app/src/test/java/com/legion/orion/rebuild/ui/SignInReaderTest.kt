package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInReaderTest {
    @Test fun splitPromptNeverPublishesAnIncompleteLinkOrCode() {
        val link = "https://auth.openai.com/codex/device"
        val code = "ABCD-12345"
        val prompt = "Open \u001b[4m$link\u001b[0m\r\nEnter this code: $code\r\n"
        for (split in 1 until prompt.length) {
            val seen = mutableListOf<Pair<String?, String?>>()
            val reader = SignInReader(Agent.Codex) { url, userCode -> seen.add(url to userCode) }
            reader.append(prompt.substring(0, split).toByteArray())
            reader.append(prompt.substring(split).toByteArray())
            assertTrue("split=$split", seen.all { (u, c) -> (u == null || u == link) && (c == null || c == code) })
            assertEquals(link to code, seen.last())
        }
    }

    @Test fun readsHiddenHyperlinkAndLabeledCode() {
        val link = "https://accounts.x.ai/activate"
        val seen = mutableListOf<Pair<String?, String?>>()
        val reader = SignInReader(Agent.Grok) { url, code -> seen.add(url to code) }
        val prompt = "See https://docs.x.ai/build/overview\n\u001b]8;;$link\u001b\\Sign in\u001b]8;;\u0007\nCode: 1A2B3C4D\n"
        prompt.toByteArray().forEach { reader.append(byteArrayOf(it)) }
        assertEquals(listOf(link to null, link to "1A2B3C4D"), seen)
    }

    @Test fun grokReadsXaiApprovalAndIgnoresTheCursorRoute() {
        val seen = mutableListOf<Pair<String?, String?>>()
        val reader = SignInReader(Agent.Grok) { url, code -> seen.add(url to code) }
        reader.append("https://cursor.com/api/auth/login?redirect_uri=%2FloginDeepControl\r\n".toByteArray())
        assertTrue(seen.isEmpty())

        val link = "https://auth.x.ai/device?user_code=ABCD-EFGH"
        "Open this URL to sign in:\r\n  $link\r\nThen enter this code:\r\n  ABCD-EFGH\r\n".toByteArray()
            .forEach { reader.append(byteArrayOf(it)) }
        assertEquals(listOf(link to null, link to "ABCD-EFGH"), seen)
    }

    @Test fun claudeReadsBrowserHandoffWithoutTreatingOAuthStateAsACode() {
        val link = "https://claude.ai/oauth/authorize?state=ABCD-12345"
        val seen = mutableListOf<Pair<String?, String?>>()
        val reader = SignInReader(Agent.Claude) { url, code -> seen.add(url to code) }
        reader.append("\u001b]7777;open;$link\u0007".toByteArray())
        assertEquals(listOf(link to null), seen)
    }

    @Test fun ignoresOtherOriginsAndUserInfo() {
        val seen = mutableListOf<Pair<String?, String?>>()
        val reader = SignInReader(Agent.Codex) { url, code -> seen.add(url to code) }
        reader.append("https://auth.openai.com.example.org/device\nhttps://user@auth.openai.com/device\n".toByteArray())
        assertTrue(seen.isEmpty())
    }
}
