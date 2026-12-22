package com.legion.orion.rebuild.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.GitAuthKind
import com.legion.orion.rebuild.ui.theme.*
import java.net.URI

internal fun projectNameIssue(name: String): String? = when {
    name.isBlank() -> "Enter a project name."
    name.trim().length > 80 -> "Use a project name of at most 80 characters."
    name.any { it.isISOControl() } || "://" in name -> "Enter a plain project name."
    else -> null
}

internal class CloneRemote private constructor(val url: String, val host: String) {
    companion object {
        fun parse(raw: String): CloneRemote? {
            val value = raw.trim()
            if (value.length !in 1..2048 || value.any { it.isISOControl() }) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.scheme != "https" || uri.rawUserInfo != null || uri.rawQuery != null ||
                uri.rawFragment != null || uri.port == 0 || uri.port > 65535 || uri.rawAuthority.endsWith(':')) return null
            val path = uri.path ?: return null
            if (path.trim('/').isBlank() || path.any { it.isISOControl() || it == '\\' } ||
                path.split('/').any { it == "." || it == ".." }) return null
            return CloneRemote(value, if (uri.port == -1 || uri.port == 443) host else "$host:${uri.port}")
        }
    }

    fun accepts(account: GitAccount) = account.authKind == GitAuthKind.HttpsToken &&
        account.secret.isNotBlank() && account.host.removeSuffix(":443").equals(host, ignoreCase = true)
}

// Kept in memory for one confirmation. Never serialize an account or print its credentials.
internal class CloneReview(val destination: String, val remote: CloneRemote, val account: GitAccount?,
                           val rememberAccount: Boolean) {
    fun arguments(): List<String> = buildList {
        add("clone")
        if (rememberAccount && account != null) {
            if (account.gitName.isNotBlank()) addAll(listOf("--config", "user.name=" + account.gitName))
            if (account.gitEmail.isNotBlank()) addAll(listOf("--config", "user.email=" + account.gitEmail))
        }
        addAll(listOf("--", remote.url, "."))
    }

    fun current(accounts: List<GitAccount>): Boolean = projectNameIssue(destination) == null &&
        (account == null || (remote.accepts(account) && accounts.singleOrNull { it.id == account.id } == account))
}

@Composable
internal fun CloneReviewDialog(
    name: String, remote: CloneRemote, accounts: List<GitAccount>,
    back: () -> Unit, add: () -> Unit, confirm: (CloneReview) -> Unit,
) {
    var selected by remember(name, remote) { mutableStateOf<GitAccount?>(null) }
    var local by remember(name, remote) { mutableStateOf(false) }
    var bind by remember { mutableStateOf(true) }
    var submitted by remember { mutableStateOf(false) }
    val account = selected
    val review = CloneReview(name, remote, account, account != null && bind)
    val changed = !review.current(accounts)
    val ready = !submitted && !changed && (local || account != null)
    OrionSheet("Review clone", back, showTitle = false) {
        BackHandler(onBack = back)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Review clone", Modifier.weight(1f), style = OrionType.sheetTitle)
            PillButton("Edit", back)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New Orion project", style = OrionType.secondary)
            Text(name, style = OrionType.rowTitle)
            Text(remote.url, style = OrionType.code)
            SectionHeader("Choose an account for " + remote.host)
            val choices = accounts.filter(remote::accepts)
            if (choices.isEmpty()) Text("No saved HTTPS token matches this host.", style = OrionType.secondary)
            for (item in choices) {
                OrionRow(item.displayTitle, subtitle = item.displayIdentity,
                    value = if (item == selected) "Selected" else if (item.isDefault) "Default" else null,
                    onClick = { selected = item; local = false })
            }
            OrionRow("Use local Git config", subtitle = "Use the Ubuntu environment and its credential helpers.",
                value = if (local) "Selected" else null, onClick = { selected = null; local = true })
            PillButton("Add account", add)
            if (account != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Remember for this project", Modifier.weight(1f), style = OrionType.body)
                    OrionSwitch(bind, { bind = it })
                }
            }
            if (changed) Text("Account changed. Choose again before cloning.", style = OrionType.secondary)
        }
        if (ready) Text(if (local) "Using local Git config" else "Using " + account?.displayTitle,
            style = OrionType.secondary)
        PillButton("Clone project", {
            if (!submitted && ready && selected === account && review.current(accounts)) {
                submitted = true
                confirm(review)
            }
        }, enabled = ready, style = PillStyle.Primary)
    }
}
