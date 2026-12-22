package com.legion.orion.rebuild.ui

import org.junit.Assert.*
import org.junit.Test

class PreviewPolicyTest {
    @Test fun localDevAndRemoteTls() {
        assertEquals("http://localhost:8080/x", PreviewPolicy.address("localhost:8080/x"))
        assertEquals("https://example.org", PreviewPolicy.address("example.org"))
        assertTrue(PreviewPolicy.accepts("http://127.0.0.1:9100/?a=1"))
    }

    @Test fun rejectInvalidInitialLoadsAndNavigation() {
        listOf("file:///private/index.html", "javascript:alert(1)", "content://foo", "data:text/html,x",
            "https://name@host/", "http://localhost.evil/", "http://127.0.0.1:88888",
            "https://unsafe\\@localhost", "http://external.org", "https://").forEach {
            assertFalse(it, PreviewPolicy.accepts(it))
        }
    }
}
