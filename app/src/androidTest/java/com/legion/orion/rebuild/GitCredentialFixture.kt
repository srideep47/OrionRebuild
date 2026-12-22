package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.runtime.*
import com.legion.orion.rebuild.ui.captureCommand
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.runBlocking

/** Synthetic protocol, overlapping leases and stale helpers. No real Git network operation. */
internal fun Instrumentation.runGitCredentialFixture(exitWithLease: Boolean = false) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val account = GitAccount(label = "Orbit", host = "code.example", username = "orbit", secret = "fake'pass")
        val cache = targetContext.cacheDir.resolve("orbit-lease").apply { mkdirs() }
        check(cache.listFiles()?.isEmpty() == true)
        val valid = "protocol=https\nhost=CODE.example:443"
        fun query(script: String, input: String = valid, op: String = "get"): String {
            val process = ProcessBuilder("/system/bin/sh", "-c", "$script $op").start()
            process.outputStream.bufferedWriter().use { it.write(input + "\n\n") }
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            return output
        }
        val first = openGitCredential(cache, account.secret)
        val script = gitCredentialScript(account, first)
        check(query(script) == "username=orbit\npassword=fake'pass\n\n")
        if (exitWithLease) {
            // Keep this descriptor owned by the synthetic instrumentation process until exit.
            exitLease = first
            report.putString("owner", android.os.Process.myPid().toString())
            return@runCatching
        }
        first.use {
            val native = runBlocking {
                captureCommand { record ->
                    val input = "printf 'protocol=https\\nhost=code.example\\n\\n' | /system/bin/sh -c \"$1 get\""
                    TerminalSession.command(listOf("/system/bin/sh", "-c", input, "fixture", script),
                        System.getenv(), cache, record)
                }
            }
            check(native.exitCode == 0 && native.output == "username=orbit\npassword=fake'pass\n\n")
            check(query(script).contains("password=fake'pass"))
            for (bad in listOf("host=code.example", "protocol=http\nhost=code.example",
                "protocol=https\nhost=code.example.invalid", "protocol=https\nhost=code.example:8443",
                "$valid\nusername=other", "$valid\nhost=other.example", "unexpected prompt")) {
                check(query(script, bad).isEmpty())
            }
            check(query(script, op = "store").isEmpty() && query(script, op = "erase").isEmpty())
            val second = account.copy(secret = "other-synthetic")
            prepareGitCommand({ openGitCredential(cache, it) }, second, listOf("fetch"), true).use { command ->
                val other = command.argv.single { it.startsWith("credential.helper=!") }.substringAfter("=!")
                check(!other.contains(second.secret) && !other.contains(first.nonce))
                check(query(other).contains("password=other-synthetic"))
                check(query(script).contains("password=fake'pass"))
                check(cache.listFiles()?.isEmpty() == true)
            }
        }
        check(query(script).isEmpty())
        check(runCatching { openGitCredential(cache.resolve("missing"), account.secret).close() }.isFailure)
        check(runCatching { openGitCredential(cache, "invalid\nsecret").close() }.isFailure)
        openGitCredential(cache, "replacement-test").use { other ->
            check(cache.listFiles()?.isEmpty() == true)
            check(query(gitCredentialScript(account, other)).contains("password=replacement-test"))
            val outdated = GitCredentialLease(other.path, first.nonce) {}
            check(query(gitCredentialScript(account, outdated)).isEmpty())
        }
        check(cache.listFiles()?.isEmpty() == true)
        report.putString("step", "Protocol, concurrent credentials, stale descriptor, replacement and empty cache passed.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

private var exitLease: GitCredentialLease? = null
