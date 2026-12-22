package com.legion.orion.rebuild.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.Base64
import java.util.Locale
import java.util.UUID

enum class GitProvider(
    val label: String,
    val defaultHost: String,
    val monogram: String,
    val accentHex: Long,
) {
    GitHub("GitHub", "github.com", "GH", 0xFF238636),
    GitLab("GitLab", "gitlab.com", "GL", 0xFFFC6D26),
    Bitbucket("Bitbucket", "bitbucket.org", "BB", 0xFF0052CC),
    Custom("Custom Host", "", "GT", 0xFF0A84FF);

    fun tokenSetupUrl(host: String): String {
        val h = host.trim().ifBlank { defaultHost }.ifBlank { "github.com" }
        return when (this) {
            GitHub -> "https://$h/settings/tokens/new?scopes=repo,read:user,user:email,workflow&description=Orion+Android"
            GitLab -> "https://$h/-/user_settings/personal_access_tokens?name=Orion+Android&scopes=api,read_repository,write_repository"
            Bitbucket -> "https://$h/account/settings/app-passwords/new"
            Custom -> "https://$h"
        }
    }

    fun sshSetupUrl(host: String): String {
        val h = host.trim().ifBlank { defaultHost }.ifBlank { "github.com" }
        return when (this) {
            GitHub -> "https://$h/settings/ssh/new"
            GitLab -> "https://$h/-/user_settings/ssh_keys"
            Bitbucket -> "https://$h/account/settings/ssh-keys/"
            Custom -> "https://$h"
        }
    }
}

enum class GitAuthKind(val label: String) {
    HttpsToken("HTTPS Token"),
    SshKey("SSH Key"),
    AuthorOnly("Author Identity"),
}

data class GitAccount(
    val id: String = "git-" + UUID.randomUUID().toString().take(8),
    val label: String,
    val provider: GitProvider = GitProvider.GitHub,
    val host: String = provider.defaultHost,
    val authKind: GitAuthKind = GitAuthKind.HttpsToken,
    val username: String = "",
    val secret: String = "",
    val sshKeyPath: String = "",
    val sshPublicKey: String = "",
    val gitName: String = "",
    val gitEmail: String = "",
    val isDefault: Boolean = false,
) {
    val displayTitle: String
        get() = label.ifBlank { username.ifBlank { gitName.ifBlank { host.ifBlank { provider.label } } } }

    val displayIdentity: String
        get() = listOfNotNull(
            username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: gitName.takeIf { it.isNotBlank() },
            host.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { provider.label }

    val commitAuthor: String
        get() = when {
            gitName.isNotBlank() && gitEmail.isNotBlank() -> "$gitName <$gitEmail>"
            gitName.isNotBlank() -> gitName
            gitEmail.isNotBlank() -> gitEmail
            username.isNotBlank() -> username
            else -> displayTitle
        }

    fun sanitizedJson(isProjectDefault: Boolean): JSONObject = JSONObject()
        .put("id", id)
        .put("label", displayTitle)
        .put("provider", provider.name)
        .put("host", host)
        .put("authKind", authKind.name)
        .put("username", username)
        .put("gitName", gitName)
        .put("gitEmail", gitEmail)
        .put("isDefault", isDefault)
        .put("isProjectDefault", isProjectDefault)
}

internal data class ResolvedGitAccount(
    val account: GitAccount?,
    val selection: String?,
    val needsPrompt: Boolean,
)

internal data class VerifiedGitProfile(
    val username: String,
    val displayName: String,
    val email: String,
)

internal const val GIT_ACCOUNT_ASK_EVERY_TIME = "__ask__"

internal class GitAccountStore(baseDir: File, private val box: SecretBox = SecretBox.device) {
    private val dir = File(baseDir, "git-accounts")
    private val accountsFile = File(dir, "accounts.json")
    private val bindingsFile = File(dir, "project-bindings.json")
    private val lock = Any()

    private var cached: List<GitAccount>? = null

    fun list(): List<GitAccount> = synchronized(lock) {
        cached?.let { return it }
        if (!accountsFile.isFile) return emptyList()
        val arr = JSONArray(accountsFile.readText(Charsets.UTF_8))
        val accounts = (0 until arr.length()).map { index ->
            requireNotNull(arr.getJSONObject(index).toGitAccount()) { "Invalid Git account record." }
        }
        // Read every entry successfully before replacing the legacy file.
        if ((0 until arr.length()).any { arr.getJSONObject(it).has("secret") }) saveAccounts(accounts)
        cached = accounts
        accounts
    }

    fun get(id: String?): GitAccount? {
        if (id.isNullOrBlank() || id == GIT_ACCOUNT_ASK_EVERY_TIME) return null
        return list().firstOrNull { it.id == id }
    }

    fun findByIdOrLabel(query: String?): GitAccount? {
        val clean = query?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val all = list()
        return all.firstOrNull { it.id == clean }
            ?: all.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: all.firstOrNull { it.username.equals(clean.removePrefix("@"), ignoreCase = true) }
            ?: all.firstOrNull { it.gitEmail.equals(clean, ignoreCase = true) }
    }

    fun defaultAccount(): GitAccount? {
        val all = list()
        return all.firstOrNull { it.isDefault } ?: all.firstOrNull()
    }

    fun upsert(account: GitAccount): List<GitAccount> = synchronized(lock) {
        val current = list().toMutableList()
        val makeDefault = account.isDefault || current.none { it.isDefault && it.id != account.id }
        val normalized = account.copy(
            host = normalizeHost(account.host, account.provider),
            isDefault = makeDefault,
        )
        val existingIdx = current.indexOfFirst { it.id == normalized.id }
        val updated = current.map { if (makeDefault) it.copy(isDefault = false) else it }.toMutableList()
        if (existingIdx >= 0) updated[existingIdx] = normalized else updated.add(normalized)
        saveAccounts(updated)
        updated
    }

    fun setDefault(id: String): List<GitAccount> = synchronized(lock) {
        val updated = list().map { it.copy(isDefault = it.id == id) }
        saveAccounts(updated)
        updated
    }

    fun remove(id: String): List<GitAccount> = synchronized(lock) {
        var remaining = list().filterNot { it.id == id }
        if (remaining.isNotEmpty() && remaining.none { it.isDefault }) {
            remaining = listOf(remaining.first().copy(isDefault = true)) + remaining.drop(1)
        }
        saveAccounts(remaining)
        val bindings = readBindings()
        val iterator = bindings.keys()
        val toRemove = mutableListOf<String>()
        while (iterator.hasNext()) {
            val k = iterator.next()
            if (bindings.optString(k) == id) toRemove += k
        }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach { bindings.remove(it) }
            saveBindings(bindings)
        }
        remaining
    }

    fun projectSelection(projectId: String): String? = synchronized(lock) {
        val raw = readBindings().optString(projectId).takeIf { it.isNotBlank() } ?: return@synchronized null
        if (raw == GIT_ACCOUNT_ASK_EVERY_TIME) return@synchronized raw
        if (list().any { it.id == raw }) raw else null
    }

    fun bindIfCurrent(projectId: String, expected: GitAccount): Boolean = synchronized(lock) {
        if (list().singleOrNull { it.id == expected.id } != expected) return@synchronized false
        setProjectSelection(projectId, expected.id)
        true
    }

    fun setProjectSelection(projectId: String, selection: String?) = synchronized(lock) {
        val bindings = readBindings()
        if (selection.isNullOrBlank()) bindings.remove(projectId)
        else bindings.put(projectId, selection)
        saveBindings(bindings)
    }

    fun resolveForProject(projectId: String): ResolvedGitAccount = synchronized(lock) {
        val all = list()
        val selection = projectSelection(projectId)
        return when {
            all.isEmpty() -> ResolvedGitAccount(null, selection, needsPrompt = false)
            selection == GIT_ACCOUNT_ASK_EVERY_TIME -> ResolvedGitAccount(null, selection, needsPrompt = true)
            selection != null -> ResolvedGitAccount(all.firstOrNull { it.id == selection }, selection, needsPrompt = false)
            all.size == 1 -> ResolvedGitAccount(all.first(), null, needsPrompt = false)
            else -> ResolvedGitAccount(defaultAccount(), null, needsPrompt = true)
        }
    }

    fun agentSummaryJson(projectId: String): JSONObject {
        val all = list()
        val resolved = resolveForProject(projectId)
        val projectAccountId = resolved.account?.id?.takeIf { resolved.selection != GIT_ACCOUNT_ASK_EVERY_TIME }
        val accountsJson = JSONArray().apply {
            all.forEach { acc -> put(acc.sanitizedJson(acc.id == projectAccountId)) }
        }
        return JSONObject()
            .put("count", all.size)
            .put("selectionMode", when {
                all.isEmpty() -> "none"
                resolved.selection == GIT_ACCOUNT_ASK_EVERY_TIME -> "ask"
                resolved.selection != null -> "pinned"
                all.size == 1 -> "single"
                else -> "unset_multiple"
            })
            .put("requiresPrompt", resolved.needsPrompt)
            .put("projectAccount", resolved.account?.sanitizedJson(true) ?: JSONObject.NULL)
            .put("accounts", accountsJson)
    }

    private fun saveAccounts(list: List<GitAccount>) {
        dir.mkdirs()
        setOwnerOnly(dir)
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        writeAtomically(accountsFile, arr.toString(), ownerOnly = true)
        cached = list.toList()
    }

    private fun readBindings(): JSONObject {
        if (!bindingsFile.isFile) return JSONObject()
        return runCatching { JSONObject(bindingsFile.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    private fun saveBindings(obj: JSONObject) {
        dir.mkdirs()
        setOwnerOnly(dir)
        writeAtomically(bindingsFile, obj.toString(), ownerOnly = true)
    }

    private fun writeAtomically(target: File, content: String, ownerOnly: Boolean) {
        val tmp = File(dir, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (ownerOnly) setOwnerOnly(tmp)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        if (ownerOnly) setOwnerOnly(target)
    }

    private fun setOwnerOnly(file: File) {
        runCatching {
            val perms = if (file.isDirectory) {
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
            } else {
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            }
            Files.setPosixFilePermissions(file.toPath(), perms)
        }
    }

    private fun GitAccount.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("provider", provider.name)
        .put("host", host)
        .put("authKind", authKind.name)
        .put("username", username)
        .put("sealedSecretV1", box.seal("git:$id", secret))
        .put("sshKeyPath", sshKeyPath)
        .put("sshPublicKey", sshPublicKey)
        .put("gitName", gitName)
        .put("gitEmail", gitEmail)
        .put("isDefault", isDefault)

    private fun JSONObject.toGitAccount(): GitAccount? {
        val id = optString("id").takeIf { it.isNotBlank() } ?: return null
        val provider = GitProvider.entries.firstOrNull { it.name == optString("provider") } ?: GitProvider.GitHub
        val authKind = GitAuthKind.entries.firstOrNull { it.name == optString("authKind") } ?: GitAuthKind.HttpsToken
        return GitAccount(
            id = id,
            label = optString("label"),
            provider = provider,
            host = optString("host", provider.defaultHost),
            authKind = authKind,
            username = optString("username"),
            secret = if (has("sealedSecretV1")) box.open("git:$id", getString("sealedSecretV1")) else optString("secret"),
            sshKeyPath = optString("sshKeyPath"),
            sshPublicKey = optString("sshPublicKey"),
            gitName = optString("gitName"),
            gitEmail = optString("gitEmail"),
            isDefault = optBoolean("isDefault", false),
        )
    }
}

internal fun normalizeHost(raw: String, provider: GitProvider): String {
    val cleaned = raw.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .lowercase(Locale.ROOT)
    return cleaned.ifBlank { provider.defaultHost }
}

internal data class GitCommandInvocation(
    val argv: List<String>,
    private val cleanup: () -> Unit = {},
) : AutoCloseable {
    override fun close() = cleanup()
}

/**
 * Builds an isolated per-invocation git command so multiple accounts on the same Git host
 * (e.g. personal vs work on github.com) never overwrite each other's credentials or global author config.
 */
internal fun prepareGitCommand(
    credential: (String) -> GitCredentialLease,
    account: GitAccount?,
    gitArgs: List<String>,
    networkCommand: Boolean,
    isolateClone: Boolean = false,
): GitCommandInvocation {
    val configArgs = mutableListOf("-c", "color.ui=false")
    if (account != null) {
        if (account.gitName.isNotBlank()) {
            configArgs += listOf("-c", "user.name=${account.gitName}")
        }
        if (account.gitEmail.isNotBlank()) {
            configArgs += listOf("-c", "user.email=${account.gitEmail}")
        }
    }

    val envArgs = mutableListOf("/usr/bin/env")
    if (networkCommand) envArgs += "GIT_TERMINAL_PROMPT=0"
    if (isolateClone) {
        // Keep a reviewed HTTPS origin from being rewritten by guest aliases or redirects.
        require(networkCommand && gitArgs.firstOrNull() == "clone" && account?.authKind == GitAuthKind.HttpsToken)
        envArgs += listOf("GIT_CONFIG_GLOBAL=/dev/null", "GIT_CONFIG_NOSYSTEM=1", "GIT_CONFIG_COUNT=0")
    }

    var lease: GitCredentialLease? = null
    try {
        if (account != null && networkCommand) {
            when (account.authKind) {
                GitAuthKind.HttpsToken -> if (account.secret.isNotBlank()) {
                    lease = credential(account.secret)
                    val script = gitCredentialScript(account, lease)
                    configArgs += listOf("-c", "credential.helper=", "-c", "credential.helper=!$script",
                        "-c", "http.followRedirects=false")
                    envArgs += "GIT_ASKPASS=/bin/false"
                }
                GitAuthKind.SshKey -> if (account.sshKeyPath.isNotBlank()) {
                    val quotedKey = shellSingleQuote(account.sshKeyPath)
                    envArgs += "GIT_SSH_COMMAND=/usr/bin/ssh -i $quotedKey -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new"
                }
                GitAuthKind.AuthorOnly -> Unit
            }
        }
        val fullArgv = envArgs + listOf("/usr/bin/git") + configArgs + gitArgs
        return GitCommandInvocation(fullArgv) { lease?.close() }
    } catch (failure: Throwable) {
        lease?.close()
        throw failure
    }
}

internal fun shellSingleQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

/**
 * Verifies HTTPS personal access token against GitHub, GitLab, Bitbucket, or Gitea/Forgejo user APIs
 * and extracts username, display name, and primary email cleanly.
 */
internal fun verifyGitTokenOverApi(
    provider: GitProvider,
    rawHost: String,
    usernameHint: String,
    token: String,
): Result<VerifiedGitProfile> = runCatching {
    val cleanToken = token.trim()
    require(cleanToken.isNotEmpty()) { "Enter an access token or password first." }
    val host = normalizeHost(rawHost, provider)
    require(host.isNotBlank()) { "Enter the Git server hostname." }

    when (provider) {
        GitProvider.GitHub -> {
            val apiBase = if (host == "github.com") "https://api.github.com" else "https://$host/api/v3"
            val userObj = JSONObject(httpGetJson("$apiBase/user", "Bearer $cleanToken"))
            val login = userObj.optString("login").ifBlank { usernameHint.trim() }
            require(login.isNotBlank()) { "Token authenticated, but GitHub returned no username." }
            val displayName = userObj.optString("name").ifBlank { login }
            var email = userObj.optString("email").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
            if (email.isBlank()) {
                runCatching {
                    val emails = JSONArray(httpGetJson("$apiBase/user/emails", "Bearer $cleanToken"))
                    for (i in 0 until emails.length()) {
                        val item = emails.optJSONObject(i) ?: continue
                        if (item.optBoolean("primary")) {
                            email = item.optString("email")
                            break
                        }
                    }
                    if (email.isBlank() && emails.length() > 0) {
                        email = emails.optJSONObject(0)?.optString("email").orEmpty()
                    }
                }
            }
            VerifiedGitProfile(login, displayName, email)
        }
        GitProvider.GitLab -> {
            val userObj = JSONObject(httpGetJson("https://$host/api/v4/user", "Bearer $cleanToken"))
            val login = userObj.optString("username").ifBlank { usernameHint.trim() }
            require(login.isNotBlank()) { "Token authenticated, but GitLab returned no username." }
            val displayName = userObj.optString("name").ifBlank { login }
            val email = userObj.optString("email").ifBlank { userObj.optString("commit_email") }
            VerifiedGitProfile(login, displayName, email)
        }
        GitProvider.Bitbucket -> {
            val authHeader = if (usernameHint.isNotBlank()) {
                val encoded = Base64.getEncoder().encodeToString("${usernameHint.trim()}:$cleanToken".toByteArray(Charsets.UTF_8))
                "Basic $encoded"
            } else "Bearer $cleanToken"
            val userObj = JSONObject(httpGetJson("https://api.bitbucket.org/2.0/user", authHeader))
            val login = userObj.optString("username").ifBlank { userObj.optString("nickname") }.ifBlank { usernameHint.trim() }
            val displayName = userObj.optString("display_name").ifBlank { login }
            VerifiedGitProfile(login, displayName, "")
        }
        GitProvider.Custom -> {
            // Try Gitea/Forgejo /api/v1/user, then GitLab /api/v4/user; fall back cleanly for plain Git servers.
            val gitea = runCatching { JSONObject(httpGetJson("https://$host/api/v1/user", "token $cleanToken")) }.getOrNull()
            if (gitea != null && (gitea.has("login") || gitea.has("username"))) {
                val login = gitea.optString("login").ifBlank { gitea.optString("username") }
                VerifiedGitProfile(login, gitea.optString("full_name").ifBlank { login }, gitea.optString("email"))
            } else {
                val gl = runCatching { JSONObject(httpGetJson("https://$host/api/v4/user", "Bearer $cleanToken")) }.getOrNull()
                if (gl != null && gl.has("username")) {
                    val login = gl.optString("username")
                    VerifiedGitProfile(login, gl.optString("name").ifBlank { login }, gl.optString("email"))
                } else {
                    val cleanUser = usernameHint.trim().ifBlank { "git" }
                    VerifiedGitProfile(cleanUser, cleanUser, "")
                }
            }
        }
    }
}

private fun httpGetJson(url: String, authorization: String): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 10_000
        readTimeout = 10_000
        setRequestProperty("Authorization", authorization)
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "Orion-Android-IDE")
    }
    try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val detail = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
            error("HTTP $code from ${URL(url).host}${if (detail.isNotBlank()) ": $detail" else ""}")
        }
        return body
    } finally {
        conn.disconnect()
    }
}
