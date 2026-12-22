package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.*
import org.junit.Assert.*
import org.junit.Test

class CloneReviewTest {
    private val remote = checkNotNull(CloneRemote.parse("https://code.example/team/sub/orbit.git"))
    private val account = GitAccount(label = "Test", host = "CODE.example", secret = "synthetic",
        gitName = "Example Developer", gitEmail = "dev@example.org")

    @Test fun rejectUnsafeRemotes() {
        for (bad in listOf("", "git@code.example:team/repo", "http://code.example/a", "file:///tmp/a",
            "https://user:token@code.example/a", "https://code.example/", "https://code.example:65536/a",
            "https://code.example/a?key=x", "https://code.example/a#x", "https://code.example/%00",
            "https://code.example/%2e%2e/a", "https://code.example/a%5Cb", "https://code.example/a b"))
            assertNull(CloneRemote.parse(bad))
    }

    @Test fun validateDisplayName() {
        assertNull(projectNameIssue("Orbit sample"))
        for (bad in listOf(" ", "a".repeat(81), remote.url, "a\nb")) assertNotNull(projectNameIssue(bad))
    }

    @Test fun matchHttpsHostAndPort() {
        assertTrue(remote.accepts(account))
        assertFalse(remote.accepts(account.copy(host = "other.example")))
        assertFalse(remote.accepts(account.copy(secret = "")))
        for (kind in listOf(GitAuthKind.AuthorOnly, GitAuthKind.SshKey))
            assertFalse(remote.accepts(account.copy(authKind = kind)))
        val custom = checkNotNull(CloneRemote.parse("https://code.example:8443/team/repo"))
        assertFalse(custom.accepts(account))
        assertTrue(custom.accepts(account.copy(host = "code.example:8443")))
        assertTrue(checkNotNull(CloneRemote.parse("https://code.example:443/team")).accepts(account))
    }

    @Test fun staleOrAmbiguousAccountRequiresReview() {
        val review = CloneReview("Orbit", remote, account, true)
        assertTrue(review.current(listOf(account, account.copy(id = "another", isDefault = true))))
        assertFalse(review.current(emptyList()))
        assertFalse(review.current(listOf(account.copy(secret = "replaced"))))
        assertFalse(review.current(listOf(account, account)))
        assertTrue(review.arguments().contains("user.name=Example Developer"))
        assertFalse(review.arguments().joinToString().contains(account.secret))
        val plain = listOf("clone", "--", remote.url, ".")
        assertEquals(plain, CloneReview("Orbit", remote, account, false).arguments())
        assertEquals(plain, CloneReview("Orbit", remote, null, false).arguments())
    }
}
