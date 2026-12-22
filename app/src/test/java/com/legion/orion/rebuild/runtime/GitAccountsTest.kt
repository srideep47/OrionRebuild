package com.legion.orion.rebuild.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitAccountsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun cloneBindsOnlyReviewedAccountAndIsolatesConfig() {
        val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val store = GitAccountStore(temp.newFolder(), SecretBox { key })
        val account = store.upsert(GitAccount(label = "Orbit", username = "tester", secret = "test-only-value")).single()
        assertTrue(store.bindIfCurrent("one", account))
        store.upsert(account.copy(secret = "changed"))
        assertFalse(store.bindIfCurrent("two", account))
        assertNull(store.projectSelection("two"))
        prepareGitCommand({ GitCredentialLease("sample", "nonce") {} }, account, listOf("clone", "--", "https://github.com/team/orbit", "."),
            networkCommand = true, isolateClone = true).use {
            assertTrue(it.argv.containsAll(listOf("GIT_CONFIG_GLOBAL=/dev/null", "GIT_CONFIG_NOSYSTEM=1",
                "GIT_CONFIG_COUNT=0", "http.followRedirects=false")))
            assertFalse(it.argv.joinToString().contains(account.secret))
        }
    }

    @Test
    fun storesMultipleAccountsOnSameHostAndResolvesProjectBindings() {
        val dir = temp.newFolder("orion-git")
        val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val box = SecretBox { key }
        val store = GitAccountStore(dir, box)

        val personal = GitAccount(
            id = "acc-personal",
            label = "Personal",
            provider = GitProvider.GitHub,
            host = "https://github.com/user",
            authKind = GitAuthKind.HttpsToken,
            username = "alice-dev",
            secret = "ghp_secret_personal_123",
            gitName = "Alice Personal",
            gitEmail = "alice@personal.dev",
            isDefault = true,
        )
        store.upsert(personal)

        // Single account resolves automatically without prompting
        val single = store.resolveForProject("proj-1")
        assertEquals("acc-personal", single.account?.id)
        assertFalse(single.needsPrompt)

        val work = GitAccount(
            id = "acc-work",
            label = "Work GitHub",
            provider = GitProvider.GitHub,
            host = "github.com",
            authKind = GitAuthKind.SshKey,
            username = "alice-corp",
            sshKeyPath = "/root/.ssh/orion_git_work",
            sshPublicKey = "ssh-ed25519 AAAA work@corp",
            gitName = "Alice Work",
            gitEmail = "alice@corp.com",
        )
        store.upsert(work)

        // Normalized host + 2 accounts with unset project requires prompt
        assertEquals("github.com", store.get("acc-personal")?.host)
        val unsetMulti = store.resolveForProject("proj-1")
        assertTrue(unsetMulti.needsPrompt)

        // Binding project pins account and clears prompt
        store.setProjectSelection("proj-1", "acc-work")
        val pinned = store.resolveForProject("proj-1")
        assertEquals("acc-work", pinned.account?.id)
        assertFalse(pinned.needsPrompt)

        // Setting project to Ask every time triggers prompt again
        store.setProjectSelection("proj-1", GIT_ACCOUNT_ASK_EVERY_TIME)
        val asking = store.resolveForProject("proj-1")
        assertTrue(asking.needsPrompt)
        assertNull(asking.account)

        // Flexible agent / user lookup by ID, label, @username, or email
        assertEquals("acc-work", store.findByIdOrLabel("Work GitHub")?.id)
        assertEquals("acc-personal", store.findByIdOrLabel("@alice-dev")?.id)
        assertEquals("acc-work", store.findByIdOrLabel("alice@corp.com")?.id)

        // AI Agent summary NEVER exposes tokens or secrets
        val summary = store.agentSummaryJson("proj-1").toString()
        assertFalse(summary.contains("ghp_secret_personal_123"))
        assertTrue(summary.contains("alice-dev"))
        assertTrue(summary.contains("alice-corp"))

        // Reloading from disk preserves accounts and removing default promotes next account cleanly
        assertFalse(dir.resolve("git-accounts/accounts.json").readText().contains(personal.secret))
        val reloaded = GitAccountStore(dir, box)
        assertEquals(personal.secret, reloaded.get(personal.id)?.secret)
        assertEquals(2, reloaded.list().size)
        reloaded.remove("acc-personal")
        assertEquals("acc-work", reloaded.defaultAccount()?.id)
    }

    @Test
    fun preparesIsolatedHttpsAndSshCommandsAndCleansAskpassScript() {
        val httpsAcc = GitAccount(
            id = "acc-https",
            label = "Work",
            provider = GitProvider.GitHub,
            host = "github.com",
            authKind = GitAuthKind.HttpsToken,
            username = "alice",
            secret = "pat'quote_test",
            gitName = "Alice Dev",
            gitEmail = "alice@example.com",
        )

        var releases = 0
        prepareGitCommand({ GitCredentialLease("handle", "nonce") { releases++ } }, httpsAcc, listOf("push", "origin", "main"), networkCommand = true).use { inv ->
            val cmd = inv.argv
            assertTrue("GIT_TERMINAL_PROMPT=0" in cmd)
            assertTrue("GIT_ASKPASS=/bin/false" in cmd)
            val helper = cmd.first { it.startsWith("credential.helper=!") }
            assertTrue(helper.contains("alice"))
            assertFalse(cmd.any { it.contains(httpsAcc.secret) || it.contains("quote_test") })
            assertEquals(0, releases)
            assertTrue("-c" in cmd && "credential.helper=" in cmd)
            assertTrue("user.name=Alice Dev" in cmd)
            assertTrue("user.email=alice@example.com" in cmd)
        }
        assertEquals(1, releases)
        assertThrows(IllegalArgumentException::class.java) {
            prepareGitCommand({ GitCredentialLease("handle", "nonce") { releases++ } },
                httpsAcc.copy(username = "a\nb"), listOf("fetch"), true)
        }
        assertEquals(2, releases)

        val sshAcc = GitAccount(
            id = "acc-ssh",
            label = "SSH",
            provider = GitProvider.GitLab,
            host = "gitlab.com",
            authKind = GitAuthKind.SshKey,
            sshKeyPath = "/root/.ssh/orion_git_123",
            gitName = "Alice SSH",
            gitEmail = "ssh@gitlab.com",
        )
        prepareGitCommand({ error("Unexpected credential") }, sshAcc, listOf("pull"), networkCommand = true).use { inv ->
            val sshEnv = inv.argv.first { it.startsWith("GIT_SSH_COMMAND=") }
            assertTrue(sshEnv.contains("/root/.ssh/orion_git_123"))
            assertTrue(sshEnv.contains("IdentitiesOnly=yes"))
        }
    }
}
