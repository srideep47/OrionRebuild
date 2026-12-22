package com.legion.orion.rebuild.runtime

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitNetworkTest {
    @get:Rule val temp = TemporaryFolder()
    private val account = GitAccount(label = "Orbit", host = "code.example", username = "orbit", secret = "fake'pass")
    private val listing = "origin\thttps://code.example/a (fetch)\norigin\thttps://write.example/a (push)\n"

    @Test fun separatePushAndFetchDestinations() {
        GitDestinations(listing, false).checkAccount(account)
        val push = GitDestinations(listing, true)
        assertEquals("https://write.example/a", push.review.entries.single())
        assertThrows(IllegalStateException::class.java) { push.checkAccount(account) }
        push.checkAccount(null)
        push.checkAccount(account.copy(host = "write.example"))
        push.recheck(listing)
        assertThrows(IllegalStateException::class.java) { push.recheck(listing.replace("/a", "/b")) }
    }

    @Test fun reviewKeepsDirectionAndReportsOmissions() {
        val many = (1..70).joinToString("") { "r$it\thttps://code.example/$it (push)\n" } + listing
        val pushes = GitDestinations(many, true).review
        assertEquals("Push", pushes.direction)
        assertEquals(71, pushes.count)
        assertEquals(7, pushes.omitted)
        assertEquals("https://code.example/64", pushes.entries.last())
        val fetch = GitDestinations(many, false).review
        assertEquals("Fetch", fetch.direction)
        assertEquals(1, fetch.count)
        assertEquals(0, fetch.omitted)
        assertEquals("git", "git".boundedGitText(3))
        assertTrue("git status".boundedGitText(3).endsWith("omitted]"))
    }

    @Test fun filterPrivateDetails() {
        val input = "https://user:sample@code.example/a https://example.org/b?token=sample\nAuthorization: Basic sample\nfake'pass"
        assertFalse(gitDisplay(input, account).contains("sample"))
        assertFalse(gitDisplay(input, account).contains(account.secret))
        assertFalse(GitDestinations(listing.replace("write.example", "user:sample@write.example"), true).review.entries.single().contains("sample"))
        assertThrows(IllegalArgumentException::class.java) { gitCredentialScript(account.copy(username = "one\ntwo"), GitCredentialLease("file", "marker") {}) }
    }

    private fun isolate(builder: ProcessBuilder, dir: File) {
        builder.environment().apply {
            put("GIT_CONFIG_GLOBAL", File(dir, "empty").path)
            put("GIT_CONFIG_NOSYSTEM", "1")
            put("GIT_TERMINAL_PROMPT", "0")
            put("GIT_ASKPASS", "false")
            put("GIT_CONFIG_COUNT", "0")
            put("GIT_CEILING_DIRECTORIES", dir.parent)
            remove("GIT_DIR")
            remove("GIT_WORK_TREE")
        }
    }

    @Test fun localRepositoryExpandsRewritesAndChecksPushChanges() {
        val dir = temp.newFolder()
        fun git(vararg args: String): String {
            val builder = ProcessBuilder("git", *args).directory(dir)
            isolate(builder, dir)
            val process = builder.start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor())
            return output
        }
        git("init", "-q")
        git("config", "url.https://code.example/.insteadOf", "orbit:")
        git("remote", "add", "origin", "orbit:sample")
        git("remote", "set-url", "--push", "origin", "https://write.example/sample")
        val before = git("remote", "-v")
        GitDestinations(before, false).checkAccount(account)
        val push = GitDestinations(before, true)
        assertThrows(IllegalStateException::class.java) { push.checkAccount(account) }
        git("remote", "set-url", "--push", "origin", "https://code.example/changed")
        val after = git("remote", "-v")
        assertThrows(IllegalStateException::class.java) { push.recheck(after) }
        GitDestinations(after, true).checkAccount(account)
    }

    @Test fun actualGitCredentialFillOffline() {
        val dir = temp.newFolder()
        val file = File(dir, "synthetic-data")
        val lease = GitCredentialLease("./synthetic-data", "marker") {}
        file.writeText("marker\nfake'pass\n")
        var script = gitCredentialScript(account, lease)
        assertFalse("fake" in script)
        fun fill(host: String, protocol: String = "https", extra: String = ""): String {
            // Win32 command-line quoting changes nested shell quotes. Give Git the identical
            // config value via its environment so its real credential handler parses the script.
            val builder = ProcessBuilder("git", "-c", "credential.helper=",
                "--config-env=credential.helper=ORBIT_HELPER", "credential", "fill").directory(dir)
            isolate(builder, dir)
            builder.environment()["ORBIT_HELPER"] = "!$script"
            val process = builder.start()
            process.outputStream.bufferedWriter().use { it.write("protocol=$protocol\nhost=$host\n$extra\n") }
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            return output
        }
        assertTrue(fill("code.example").contains("password=fake'pass"))
        assertTrue(fill("CODE.example:443").contains("username=orbit"))
        for (bad in listOf("code.example:80", "code.example.other", "other.example", "code.example:8443"))
            assertFalse(fill(bad).contains("password="))
        assertFalse(fill("code.example", "http").contains("password="))
        assertFalse(fill("code.example", extra = "username=other\n").contains("password="))
        file.writeText("different-marker\nother\n")
        assertFalse(fill("code.example").contains("password="))
        file.writeText("marker\nfake'pass\n")
        script = gitCredentialScript(account.copy(host = "code.example:8443"), lease)
        assertTrue(fill("code.example:8443").contains("password="))
        assertFalse(fill("code.example").contains("password="))
    }
}
