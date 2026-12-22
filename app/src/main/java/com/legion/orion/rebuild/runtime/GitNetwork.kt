package com.legion.orion.rebuild.runtime

import java.net.URI
import java.util.Locale

private val webAddress = Regex("""(?i)https?://[^\s"<>]+""")
private val authHeader = Regex("""(?i)(?:proxy-)?authorization\s*:[^\r\n]*""")

internal fun gitDisplay(text: String, account: GitAccount? = null): String {
    val masked = webAddress.replace(text) {
        if (it.value.any { c -> c in "@?#" }) "[private Git URL]" else it.value
    }
    val safe = authHeader.replace(masked, "[private header]")
    return account?.secret?.takeIf { it.isNotBlank() }?.let { safe.replace(it, "[private]") } ?: safe
}

data class GitDestinationReview(val direction: String, val entries: List<String>, val omitted: Int) {
    val count get() = entries.size + omitted
}

internal fun String.boundedGitText(limit: Int): String =
    if (length <= limit) this else take(limit) + "\n[Additional text omitted]"

/** Git expands URL rewrites and separate push destinations in remote -v. Keep raw lines private. */
internal class GitDestinations(private val listing: String, push: Boolean, private val defaultRemote: Boolean = true) {
    private val destinations = listing.lineSequence().filter { it.endsWith(if (push) " (push)" else " (fetch)") }
        .map { it.substringAfter('\t').substringBeforeLast(" (") }.toList()

    val review = GitDestinationReview(
        direction = if (push) "Push" else "Fetch",
        entries = destinations.take(64).map { gitDisplay(it).boundedGitText(2048) },
        omitted = (destinations.size - 64).coerceAtLeast(0),
    )

    fun recheck(current: String) {
        check(listing == current) { "Git remotes changed. Review the destinations and retry." }
    }

    fun checkAccount(account: GitAccount?) {
        if (account?.authKind != GitAuthKind.HttpsToken) return
        if (defaultRemote && destinations.size == 1) {
            val uri = runCatching { URI(destinations.single()) }.getOrNull()
            check(uri?.scheme == "https" && uri.host != null && uri.rawUserInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null &&
                uri.rawAuthority.removeSuffix(":443").equals(account.host.removeSuffix(":443"), true)) {
                "The Git destination does not match this HTTPS account. Check the remote or choose local Git config."
            }
        }
    }
}

/** Git credential protocol. Never return a password for an arbitrary askpass prompt. */
internal fun gitCredentialScript(account: GitAccount, lease: GitCredentialLease): String {
    val host = account.host.removeSuffix(":443").lowercase(Locale.ROOT)
    val username = account.username.ifBlank { "x-access-token" }
    require(host.isNotBlank() && listOf(host, username, account.secret).none { value ->
        value.any { it.isISOControl() }
    }) { "Invalid Git credentials. Edit the account and try again." }
    val authorities = if (':' !in host || host.endsWith(']')) listOf(host, "$host:443") else listOf(host)
    val accepted = authorities.joinToString("|") { shellSingleQuote(it) }
    val user = shellSingleQuote(username)
    val path = shellSingleQuote(lease.path)
    val nonce = shellSingleQuote(lease.nonce)
    return """
        orion_credential() {
        [ "${'$'}1" = get ] || exit 0
        protocol= host= username=
        while IFS= read -r line; do
          case "${'$'}line" in
            '') break ;;
            protocol=*) [ -z "${'$'}protocol" ] || exit 1; protocol=${'$'}{line#protocol=} ;;
            host=*) [ -z "${'$'}host" ] || exit 1; host=${'$'}{line#host=} ;;
            username=*) username=${'$'}{line#username=} ;;
          esac
        done
        [ "${'$'}protocol" = https ] || exit 1
        case "${'$'}(printf '%s' "${'$'}host" | LC_ALL=C tr 'A-Z' 'a-z')" in
          $accepted) ;;
          *) exit 1 ;;
        esac
        [ -z "${'$'}username" ] || [ "${'$'}username" = $user ] || exit 1
        unset marker password
        [ -f $path ] || exit 1
        {
            IFS= read -r marker && [ "${'$'}marker" = $nonce ] || exit 1
            IFS= read -r password && [ -n "${'$'}password" ] || exit 1
        } < $path || exit 1
        printf 'username=%s\npassword=%s\n\n' $user "${'$'}password"
        }
        orion_credential
    """.trimIndent()
}
