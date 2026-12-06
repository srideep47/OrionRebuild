package com.legion.orion.rebuild.ui

import java.io.File
import java.net.URI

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
    Agent.Codex -> SignInPlan(SignInKind.DeviceCode, "exec codex login --device-auth", listOf("root/.codex/auth.json"))
    // Keep Grok's device flow non-interactive while Orion reads and presents its browser handoff.
    Agent.Grok -> SignInPlan(SignInKind.DeviceCode,
        "set -o pipefail\ngrok login --device-auth </dev/null 2>&1 | cat", listOf("root/.grok/auth.json"))
    Agent.Claude -> SignInPlan(SignInKind.PasteCode, "exec claude auth login --claudeai",
        listOf("root/.claude/.credentials.json", "root/.claude/credentials.json"))
    Agent.Gemini -> SignInPlan(SignInKind.Interactive, "exec gemini", listOf("root/.gemini/oauth_creds.json"))
    Agent.Antigravity -> SignInPlan(SignInKind.Interactive, """
        if agy acp --help 2>&1 | grep -Eq '^[[:space:]]*--login([[:space:]=,]|$)'; then
            exec agy acp --login
        fi
        exec agy
    """.trimIndent(), emptyList())
}

internal enum class SignInPhase { Starting, Waiting, SignedIn, Failed }

internal data class SignInState(
    val agent: Agent,
    val attempt: Long,
    val phase: SignInPhase = SignInPhase.Starting,
    val url: String? = null,
    val code: String? = null,
    val message: String = "",
)

/** Reads a sign-in CLI's output as it arrives and pulls out the link and the device code. */
internal class SignInReader(private val agent: Agent, private val onChange: (url: String?, code: String?) -> Unit) {
    private val text = StringBuilder()
    private var url: String? = null
    private var code: String? = null

    @Synchronized fun append(bytes: ByteArray) {
        text.append(String(bytes, Charsets.UTF_8))
        if (text.length > 32_768) text.delete(0, text.length - 32_768)
        // The PTY can split a URL, code or escape sequence anywhere. Publish only delimited tokens.
        val plain = text.toString()
            .replace(OSC) {
                val fields = it.groupValues[1].split(';', limit = 3)
                if (fields.size == 3 && (fields[0] == "8" || fields.take(2) == listOf("7777", "open"))) {
                    " ${fields[2]} "
                } else " "
            }
            .substringBefore("\u001b]")
            .replace(CSI, " ")
        val nextUrl = url ?: URL.findAll(plain).map { it.value.trimEnd('.', ',', ')', ']') }.firstOrNull(::isSignInUrl)
        val withoutUrls = plain.replace(URL, " ")
        val nextCode = if (agent.signInPlan().kind == SignInKind.DeviceCode) {
            code ?: CODE.find(withoutUrls)?.value ?: LABELED_CODE.find(withoutUrls)?.groupValues?.get(1)
        } else null
        if (nextUrl != url || nextCode != code) {
            url = nextUrl
            code = nextCode
            onChange(url, code)
        }
    }

    private fun isSignInUrl(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (uri.scheme != "https" || uri.userInfo != null || host.startsWith("docs.") || host.startsWith("developers.")) return false
        val domains = when (agent) {
            Agent.Codex -> listOf("openai.com", "chatgpt.com")
            Agent.Grok -> listOf("x.ai", "grok.com", "x.com")
            Agent.Claude -> listOf("claude.com", "claude.ai", "anthropic.com")
            else -> return false
        }
        return domains.any { host == it || host.endsWith(".$it") } && !uri.path.isNullOrBlank() && uri.path != "/"
    }

    private companion object {
        val OSC = Regex("\u001b\\]([^\u0007\u001b]*)(?:\u0007|\u001b\\\\)")
        val CSI = Regex("\u001b\\[[0-?]*[ -/]*[@-~]")
        val URL = Regex("""https://[^\s\p{Cntrl}"'<>]+(?=[\s"'<>])""")
        val CODE = Regex("""(?<![\w/-])[A-Z0-9]{4,12}-[A-Z0-9]{4,12}(?=[\s.,)])""")
        val LABELED_CODE = Regex("""(?i:\bcode)\s*[:=]\s*([A-Z0-9]{6,12})(?=[\s.,)])""")
    }
}

internal fun signedIn(agent: Agent, guest: (String) -> File): Boolean? {
    val files = agent.signInPlan().credentials
    if (files.isEmpty()) return null
    return files.any { path -> guest(path).let { it.isFile && it.length() > 2 } }
}
