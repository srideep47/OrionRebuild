package com.legion.orion.rebuild.ui

import com.legion.orion.terminal.TerminalSession
import java.io.File

/**
 * How each coding agent signs in on a phone. Device-code flows need no browser inside Linux and no
 * loopback callback: the CLI prints a link and a short code, the user approves in any browser (on this
 * phone or another device), and the CLI polls until it is done. Claude Code prints a link and waits for
 * the code its page shows, which Orion types into the waiting CLI. The tools store their own credentials;
 * Orion never sees a password.
 */
internal enum class SignInKind { DeviceCode, PasteCode, Interactive }

internal data class SignInPlan(val kind: SignInKind, val command: String, val credentials: List<String>)

internal fun Agent.signInPlan(): SignInPlan = when (this) {
    Agent.Codex -> SignInPlan(SignInKind.DeviceCode, "codex login --device-auth", listOf("root/.codex/auth.json"))
    Agent.Grok -> SignInPlan(SignInKind.DeviceCode, "grok login --device-auth", listOf("root/.grok/auth.json"))
    Agent.Claude -> SignInPlan(SignInKind.PasteCode, "claude auth login --claudeai",
        listOf("root/.claude/.credentials.json", "root/.claude/credentials.json"))
    // These sign in on first launch inside their own interface. Links they open reach the Android browser.
    Agent.Gemini -> SignInPlan(SignInKind.Interactive, "gemini", listOf("root/.gemini/oauth_creds.json"))
    Agent.Antigravity -> SignInPlan(SignInKind.Interactive, "agy", emptyList())
}

internal enum class SignInPhase { Starting, Waiting, SignedIn, Failed }

internal data class SignInState(
    val agent: Agent,
    val phase: SignInPhase = SignInPhase.Starting,
    val url: String? = null,
    val code: String? = null,
    val message: String = "",
)

/** Reads a sign-in CLI's output as it arrives and pulls out the link and the device code. */
internal class SignInReader(private val onChange: (url: String?, code: String?) -> Unit) {
    private val text = StringBuilder()
    private var url: String? = null
    private var code: String? = null

    @Synchronized fun append(bytes: ByteArray) {
        text.append(String(bytes, Charsets.UTF_8))
        // Hyperlinks (OSC 8), Orion's own browser hand-off (OSC 7777) and colours are not part of the text.
        val plain = text.toString()
            .replace(Regex("\u001b\\][^\u0007\u001b]*(?:\u0007|\u001b\\\\)"), " ")
            .replace(Regex("\u001b\\[[0-?]*[ -/]*[@-~]"), "")
            .replace('\r', '\n')
        val nextUrl = url ?: URL.find(plain)?.value?.trimEnd('.', ',', ')', ']', '"', '\'')
        val nextCode = code ?: CODE.find(plain)?.groupValues?.get(1)
        if (nextUrl != url || nextCode != code) {
            url = nextUrl
            code = nextCode
            onChange(url, code)
        }
    }

    @Synchronized fun tail(): String = text.toString()
        .replace(Regex("\u001b\\][^\u0007\u001b]*(?:\u0007|\u001b\\\\)"), " ")
        .replace(Regex("\u001b\\[[0-?]*[ -/]*[@-~]"), "")
        .lines().map(String::trim).filter(String::isNotEmpty).takeLast(3).joinToString(" ").take(240)

    private companion object {
        val URL = Regex("https://[^\\s\"'<>]+")
        /** Match the shape, not the wording around it: codes print as ABCD-EFGH or ABCD-1234. */
        val CODE = Regex("\\b([A-Z0-9]{4,}-[A-Z0-9]{4,})\\b")
    }
}

internal fun signedIn(agent: Agent, guest: (String) -> File): Boolean? {
    val files = agent.signInPlan().credentials
    if (files.isEmpty()) return null
    return files.any { path -> guest(path).let { it.isFile && it.length() > 2 } }
}

/** A running sign-in, kept so a pasted code can reach the CLI and the flow can be cancelled. */
internal class SignInSession(val agent: Agent, val terminal: TerminalSession)
