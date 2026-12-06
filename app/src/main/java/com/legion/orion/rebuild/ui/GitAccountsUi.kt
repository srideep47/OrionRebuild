package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.GIT_ACCOUNT_ASK_EVERY_TIME
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.GitAuthKind
import com.legion.orion.rebuild.runtime.GitProvider
import com.legion.orion.rebuild.runtime.normalizeHost
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.launch
import java.util.UUID

internal fun resolveProjectGitSummary(
    accounts: List<GitAccount>,
    binding: String?,
): Pair<GitAccount?, String> {
    if (accounts.isEmpty()) return null to "No Git account"
    if (binding == GIT_ACCOUNT_ASK_EVERY_TIME) return null to "Ask every time"
    if (!binding.isNullOrBlank()) {
        val pinned = accounts.firstOrNull { it.id == binding }
        if (pinned != null) return pinned to pinned.displayTitle
    }
    if (accounts.size == 1) return accounts.first() to accounts.first().displayTitle
    val fallback = accounts.firstOrNull { it.isDefault } ?: accounts.first()
    return null to "Ask (${accounts.size} accounts · ${fallback.displayTitle})"
}

@Composable
internal fun GitAccountAvatar(account: GitAccount?, size: Dp = 36.dp) {
    val bg = account?.let { Color(it.provider.accentHex) } ?: OrionColors.surface3
    val label = account?.provider?.monogram ?: "GT"
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * .28f)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = OrionType.rowTitle.copy(fontSize = (size.value * .34f).sp, fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
internal fun GitAccountPromptDialog(
    prompt: GitAccountPromptState,
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
) {
    val accounts = state.gitAccounts
    var rememberChoice by remember(prompt.id) { mutableStateOf(!prompt.fromAgent) }
    var addingAccount by remember(prompt.id) { mutableStateOf(false) }

    if (addingAccount) {
        AddEditGitAccountSheet(
            initial = null,
            model = model,
            onDismiss = { addingAccount = false },
            onSaved = { saved ->
                model.saveGitAccount(saved)
                addingAccount = false
            },
        )
        return
    }

    OrionSheet(
        title = prompt.title,
        onDismiss = { model.cancelGitAccountPrompt(prompt.id) },
        showTitle = false,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(OrionColors.accentTint),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OrionIcons.Git, null, Modifier.size(18.dp), tint = OrionColors.accentText)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(prompt.title, style = OrionType.sheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (prompt.fromAgent) {
                            Box(Modifier.clip(OrionShapes.pill).background(OrionColors.needsYou.copy(alpha = .18f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)) {
                                Text("Agent", style = OrionType.rowTitle.copy(fontSize = 10.5.sp, color = OrionColors.needsYouText))
                            }
                        }
                    }
                    Text(prompt.projectName, style = OrionType.secondary.copy(fontSize = 13.sp), maxLines = 1)
                }
                PillButton("Cancel", { model.cancelGitAccountPrompt(prompt.id) }, style = PillStyle.Plain)
            }

            if (prompt.actionSummary.isNotBlank()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF0C0D10))
                        .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        prompt.actionSummary,
                        style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (accounts.isEmpty()) {
                ListCard(color = OrionColors.surface2) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No Git accounts added yet", style = OrionType.rowTitle.copy(fontSize = 15.sp))
                        Text(
                            "Add a GitHub, GitLab, Bitbucket, or SSH account to push, pull, and sign commits cleanly.",
                            style = OrionType.secondary.copy(fontSize = 13.sp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Add & sign in", { addingAccount = true }, style = PillStyle.Primary)
                            if (prompt.allowLocalFallback) {
                                PillButton("Use local config", { model.resolveGitAccountPromptFallback(prompt.id) }, style = PillStyle.Neutral)
                            }
                        }
                    }
                }
            } else {
                SectionHeader("Choose account")
                ListCard(color = OrionColors.surface2) {
                    accounts.forEachIndexed { idx, acc ->
                        val isPreselected = acc.id == prompt.preselectedAccountId
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    model.resolveGitAccountPrompt(prompt.id, acc.id, rememberChoice)
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            GitAccountAvatar(acc, 34.dp)
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(acc.displayTitle, style = OrionType.rowTitle.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (acc.isDefault) {
                                        Box(Modifier.clip(OrionShapes.pill).background(OrionColors.surface3)
                                            .padding(horizontal = 6.dp, vertical = 1.dp)) {
                                            Text("Default", style = OrionType.secondary.copy(fontSize = 10.sp))
                                        }
                                    }
                                    if (isPreselected) {
                                        Box(Modifier.clip(OrionShapes.pill).background(OrionColors.accentTint)
                                            .padding(horizontal = 6.dp, vertical = 1.dp)) {
                                            Text("Suggested", style = OrionType.secondary.copy(fontSize = 10.sp, color = OrionColors.accentText))
                                        }
                                    }
                                }
                                Text(acc.displayIdentity, style = OrionType.secondary.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(acc.commitAuthor, style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(acc.authKind.label, style = OrionType.secondary.copy(fontSize = 11.5.sp, color = OrionColors.accentText))
                            Icon(OrionIcons.Forward, null, Modifier.size(14.dp), tint = OrionColors.secondaryLabel)
                        }
                        if (idx < accounts.lastIndex) HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                    }
                }

                ListCard(color = OrionColors.surface2) {
                    OrionRow(
                        title = "Remember for ${prompt.projectName}",
                        onClick = { rememberChoice = !rememberChoice },
                        trailing = { OrionSwitch(rememberChoice, null) },
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton("+ Add account", { addingAccount = true }, style = PillStyle.Tinted)
                    Spacer(Modifier.weight(1f))
                    if (prompt.allowLocalFallback) {
                        PillButton("Local config", { model.resolveGitAccountPromptFallback(prompt.id) }, style = PillStyle.Plain)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProjectGitAccountSheet(
    projectId: String,
    projectName: String,
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    onManageAccounts: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accounts = state.gitAccounts
    val currentBinding = state.projectGitBindings[projectId]
    OrionSheet("Git account · $projectName", onDismiss, subtitle = "Used by Git tab and AI agents") {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (accounts.isEmpty()) {
                ListCard(color = OrionColors.surface2) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No Git accounts configured", style = OrionType.rowTitle.copy(fontSize = 15.sp))
                        Text("Sign in or add your GitHub, GitLab, or SSH accounts so Orion can authenticate pushes, pulls, and commits.",
                            style = OrionType.secondary.copy(fontSize = 13.sp))
                        PillButton("Add Git account", { onDismiss(); onManageAccounts() }, style = PillStyle.Primary)
                    }
                }
            } else {
                ListCard(color = OrionColors.surface2) {
                    accounts.forEachIndexed { idx, acc ->
                        val active = currentBinding == acc.id || (currentBinding == null && accounts.size == 1)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    model.setProjectGitAccount(projectId, acc.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GitAccountAvatar(acc, 32.dp)
                            Column(Modifier.weight(1f)) {
                                Text(acc.displayTitle, style = OrionType.rowTitle.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${acc.displayIdentity} · ${acc.commitAuthor}", style = OrionType.secondary.copy(fontSize = 12.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (active) Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                        }
                        HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                    }
                    val asking = currentBinding == GIT_ACCOUNT_ASK_EVERY_TIME || (currentBinding == null && accounts.size > 1)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                model.setProjectGitAccount(projectId, GIT_ACCOUNT_ASK_EVERY_TIME)
                                onDismiss()
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(OrionColors.needsYou.copy(alpha = .16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OrionIcons.More, null, Modifier.size(16.dp), tint = OrionColors.needsYouText)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Ask every time", style = OrionType.rowTitle.copy(fontSize = 15.sp))
                            Text("Show an account popup on commit, push, pull, or agent actions", style = OrionType.secondary.copy(fontSize = 12.sp))
                        }
                        if (asking) Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                    }
                }
                PillButton("Add or manage Git accounts…", { onDismiss(); onManageAccounts() }, Modifier.fillMaxWidth(), style = PillStyle.Tinted)
            }
        }
    }
}

@Composable
internal fun GitAccountsManagerSheet(
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    projectId: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts = state.gitAccounts
    val projectBinding = projectId?.let { state.projectGitBindings[it] }
    var editingAccount by remember { mutableStateOf<GitAccount?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var testingId by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<Pair<String, String>?>(null) }
    var detecting by remember { mutableStateOf(false) }
    var detectedList by remember { mutableStateOf<List<GitAccount>>(emptyList()) }

    if (showEditor) {
        AddEditGitAccountSheet(
            initial = editingAccount,
            model = model,
            onDismiss = { showEditor = false; editingAccount = null },
            onSaved = { saved ->
                model.saveGitAccount(saved)
                showEditor = false
                editingAccount = null
            },
        )
        return
    }

    OrionSheet("Git accounts", onDismiss, subtitle = "Sign in to multiple accounts & switch per project or action") {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("+ Add Git account", {
                    editingAccount = null
                    showEditor = true
                }, style = PillStyle.Primary)
                PillButton(if (detecting) "Scanning…" else "Import CLI", {
                    if (!detecting) {
                        detecting = true
                        scope.launch {
                            detectedList = model.detectLocalGitAccounts()
                            detecting = false
                            if (detectedList.isEmpty()) model.notice("No existing gh CLI or .git-credentials found.")
                        }
                    }
                }, style = PillStyle.Tinted, enabled = !detecting)
            }

            if (detectedList.isNotEmpty()) {
                SectionHeader("Detected on this phone")
                ListCard(color = OrionColors.surface2) {
                    detectedList.forEachIndexed { idx, det ->
                        val already = accounts.any { it.host.equals(det.host, true) && it.username.equals(det.username, true) }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GitAccountAvatar(det, 32.dp)
                            Column(Modifier.weight(1f)) {
                                Text(det.displayTitle, style = OrionType.rowTitle.copy(fontSize = 14.5.sp))
                                Text("${det.displayIdentity} · ${det.authKind.label}", style = OrionType.secondary.copy(fontSize = 12.sp))
                            }
                            PillButton(if (already) "Added" else "Import", {
                                model.saveGitAccount(det)
                                detectedList = detectedList.filterNot { it.id == det.id }
                            }, style = if (already) PillStyle.Neutral else PillStyle.Primary, enabled = !already)
                        }
                        if (idx < detectedList.lastIndex) HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                    }
                }
            }

            if (accounts.isEmpty()) {
                ListCard(color = OrionColors.surface2) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No Git accounts added yet", style = OrionType.rowTitle.copy(fontSize = 16.sp))
                        Text(
                            "Add multiple GitHub, GitLab, Bitbucket, or SSH accounts (for example Personal and Work). Orion prompts cleanly or binds per project, and AI agents can pick the account you choose.",
                            style = OrionType.secondary.copy(fontSize = 13.5.sp),
                        )
                    }
                }
            } else {
                SectionHeader("Saved accounts (${accounts.size})")
                accounts.forEach { acc ->
                    val isProjectActive = projectId != null && projectBinding == acc.id
                    ListCard(color = OrionColors.surface2) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                                GitAccountAvatar(acc, 38.dp)
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(acc.displayTitle, style = OrionType.rowTitle.copy(fontSize = 15.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (acc.isDefault) {
                                            Box(Modifier.clip(OrionShapes.pill).background(OrionColors.accentTint).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                                Text("Default", style = OrionType.rowTitle.copy(fontSize = 10.sp, color = OrionColors.accentText))
                                            }
                                        }
                                        if (isProjectActive) {
                                            Box(Modifier.clip(OrionShapes.pill).background(OrionColors.finished.copy(alpha = .18f))
                                                .padding(horizontal = 7.dp, vertical = 2.dp)) {
                                                Text("This project", style = OrionType.rowTitle.copy(fontSize = 10.sp, color = OrionColors.finished))
                                            }
                                        }
                                    }
                                    Text("${acc.displayIdentity} · ${acc.authKind.label}", style = OrionType.secondary.copy(fontSize = 12.5.sp),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(acc.commitAuthor, style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            testResult?.takeIf { it.first == acc.id }?.let { (_, msg) ->
                                Text(msg, style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.accentText))
                            }

                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (projectId != null && !isProjectActive) {
                                    PillButton("Use for project", {
                                        model.setProjectGitAccount(projectId, acc.id)
                                    }, style = PillStyle.Primary)
                                }
                                if (!acc.isDefault) {
                                    PillButton("Set default", { model.setDefaultGitAccount(acc.id) })
                                }
                                PillButton(if (testingId == acc.id) "Testing…" else "Test", {
                                    if (testingId == null) {
                                        testingId = acc.id
                                        scope.launch {
                                            val res = model.testGitAccountConnection(acc)
                                            testResult = acc.id to res.getOrElse { it.message ?: "Connection failed" }
                                            testingId = null
                                        }
                                    }
                                }, enabled = testingId == null)
                                if (acc.sshPublicKey.isNotBlank()) {
                                    PillButton("Copy SSH key", {
                                        context.getSystemService(ClipboardManager::class.java)
                                            ?.setPrimaryClip(ClipData.newPlainText("SSH public key", acc.sshPublicKey))
                                        model.notice("SSH public key copied")
                                    })
                                }
                                PillButton("Edit", {
                                    editingAccount = acc
                                    showEditor = true
                                })
                                PillButton("Remove", { model.removeGitAccount(acc.id) }, style = PillStyle.Destructive)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddEditGitAccountSheet(
    initial: GitAccount?,
    model: WorkspaceViewModel,
    onDismiss: () -> Unit,
    onSaved: (GitAccount) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by rememberSaveable(initial?.id) { mutableStateOf(initial?.provider ?: GitProvider.GitHub) }
    var authKind by rememberSaveable(initial?.id) { mutableStateOf(initial?.authKind ?: GitAuthKind.HttpsToken) }
    var label by rememberSaveable(initial?.id) { mutableStateOf(initial?.label.orEmpty()) }
    var host by rememberSaveable(initial?.id) { mutableStateOf(initial?.host ?: provider.defaultHost) }
    var username by rememberSaveable(initial?.id) { mutableStateOf(initial?.username.orEmpty()) }
    var secret by rememberSaveable(initial?.id) { mutableStateOf(initial?.secret.orEmpty()) }
    var gitName by rememberSaveable(initial?.id) { mutableStateOf(initial?.gitName.orEmpty()) }
    var gitEmail by rememberSaveable(initial?.id) { mutableStateOf(initial?.gitEmail.orEmpty()) }
    var sshKeyPath by rememberSaveable(initial?.id) { mutableStateOf(initial?.sshKeyPath.orEmpty()) }
    var sshPublicKey by rememberSaveable(initial?.id) { mutableStateOf(initial?.sshPublicKey.orEmpty()) }
    var isDefault by rememberSaveable(initial?.id) { mutableStateOf(initial?.isDefault ?: false) }

    var verifying by remember { mutableStateOf(false) }
    var generatingSsh by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun openBrowserUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            model.notice("Could not open browser: ${it.message}")
        }
    }

    OrionSheet(
        title = if (initial == null) "Add Git account" else "Edit ${initial.displayTitle}",
        onDismiss = onDismiss,
        subtitle = "Isolated credentials per account",
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 580.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader("Provider")
            SegmentedControl(
                GitProvider.entries.map { if (it == GitProvider.Custom) "Custom" else it.label },
                provider.ordinal,
                { idx ->
                    val next = GitProvider.entries[idx]
                    if (host.isBlank() || host == provider.defaultHost) host = next.defaultHost
                    provider = next
                },
                trackColor = OrionColors.surface2,
                segmentHeight = 32.dp,
            )

            SectionHeader("Sign-in method")
            SegmentedControl(
                listOf("Browser Token", "SSH Key", "Author Only"),
                authKind.ordinal,
                { authKind = GitAuthKind.entries[it] },
                trackColor = OrionColors.surface2,
                segmentHeight = 32.dp,
            )

            when (authKind) {
                GitAuthKind.HttpsToken -> {
                    ListCard(color = OrionColors.surface2) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("1. Open ${provider.label} to create/copy an access token, then paste below to verify & auto-fill your profile.",
                                style = OrionType.secondary.copy(fontSize = 12.5.sp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton("Open ${provider.label} Sign-in ›", {
                                    openBrowserUrl(provider.tokenSetupUrl(host))
                                }, style = PillStyle.Tinted)
                            }
                            if (provider == GitProvider.Custom || host != provider.defaultHost) {
                                OrionField(host, { host = it }, "Host (e.g. git.company.com)", mono = true, keyboard = CodeKeyboard, fill = OrionColors.surface1)
                            }
                            OrionField(secret, { secret = it; statusText = null },
                                if (provider == GitProvider.GitHub) "Paste GitHub token (ghp_… / github_pat_…)" else "Paste personal access token / password",
                                mono = true, keyboard = CodeKeyboard, fill = OrionColors.surface1)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                PillButton(
                                    if (verifying) "Verifying…" else "Verify & Fill Profile",
                                    {
                                        if (!verifying) {
                                            verifying = true
                                            statusText = null
                                            scope.launch {
                                                val res = model.verifyGitAccountToken(provider, host, username, secret)
                                                verifying = false
                                                res.onSuccess { profile ->
                                                    username = profile.username
                                                    if (gitName.isBlank()) gitName = profile.displayName
                                                    if (gitEmail.isBlank() && profile.email.isNotBlank()) gitEmail = profile.email
                                                    if (label.isBlank()) label = "${profile.username} · ${provider.label}"
                                                    statusText = true to "Signed in as @${profile.username}${if (profile.email.isNotBlank()) " (${profile.email})" else ""}"
                                                }.onFailure { err ->
                                                    statusText = false to (err.message ?: "Verification failed")
                                                }
                                            }
                                        }
                                    },
                                    style = PillStyle.Primary,
                                    enabled = !verifying && secret.isNotBlank(),
                                )
                                if (verifying) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = OrionColors.accentText)
                            }
                        }
                    }
                }
                GitAuthKind.SshKey -> {
                    ListCard(color = OrionColors.surface2) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Generate a dedicated Ed25519 SSH key stored inside Orion Linux so each account has its own SSH identity.",
                                style = OrionType.secondary.copy(fontSize = 12.5.sp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(if (generatingSsh) "Generating…" else if (sshPublicKey.isBlank()) "Generate SSH Key" else "Regenerate Key", {
                                    if (!generatingSsh) {
                                        generatingSsh = true
                                        scope.launch {
                                            val res = model.generateGitSshKey(label.ifBlank { provider.label }, gitEmail)
                                            generatingSsh = false
                                            res.onSuccess { (path, pub) ->
                                                sshKeyPath = path
                                                sshPublicKey = pub
                                                statusText = true to "SSH key generated at $path"
                                            }.onFailure { err ->
                                                statusText = false to (err.message ?: "SSH key generation failed")
                                            }
                                        }
                                    }
                                }, style = PillStyle.Primary, enabled = !generatingSsh)
                                PillButton("Add SSH key in Browser ›", { openBrowserUrl(provider.sshSetupUrl(host)) }, style = PillStyle.Tinted)
                            }
                            if (sshPublicKey.isNotBlank()) {
                                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0C10)).padding(9.dp)) {
                                    Text(sshPublicKey, style = OrionType.code.copy(fontSize = 11.sp, color = OrionColors.secondaryLabel),
                                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                                PillButton("Copy public key", {
                                    val clip = ClipData.newPlainText("SSH key", sshPublicKey).apply {
                                        description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", false) }
                                    }
                                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                                    model.notice("Public SSH key copied")
                                })
                            }
                        }
                    }
                }
                GitAuthKind.AuthorOnly -> {
                    ListCard(color = OrionColors.surface2) {
                        Text(
                            "Sets git user.name and user.email for commits without overriding remote HTTPS/SSH credentials.",
                            Modifier.padding(12.dp),
                            style = OrionType.secondary.copy(fontSize = 12.5.sp),
                        )
                    }
                }
            }

            statusText?.let { (ok, msg) ->
                Text(
                    msg,
                    style = OrionType.code.copy(fontSize = 12.sp, color = if (ok) OrionColors.finished else OrionColors.failedText),
                )
            }

            SectionHeader("Identity & Label")
            ListCard(color = OrionColors.surface2) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrionField(label, { label = it }, "Label (e.g. Work, Personal)", fill = OrionColors.surface1)
                    if (authKind != GitAuthKind.AuthorOnly) {
                        OrionField(host, { host = it }, "Host (e.g. github.com)", mono = true, keyboard = CodeKeyboard, fill = OrionColors.surface1)
                        OrionField(username, { username = it }, "Username / handle (e.g. alice)", mono = true, keyboard = CodeKeyboard, fill = OrionColors.surface1)
                    }
                    OrionField(gitName, { gitName = it }, "Git commit author name", fill = OrionColors.surface1)
                    OrionField(gitEmail, { gitEmail = it }, "Git commit author email", mono = true, keyboard = CodeKeyboard, fill = OrionColors.surface1)
                }
                HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                OrionRow("Set as default account", onClick = { isDefault = !isDefault }, trailing = { OrionSwitch(isDefault, null) })
            }

            val canSave = (label.isNotBlank() || username.isNotBlank() || gitName.isNotBlank()) &&
                when (authKind) {
                    GitAuthKind.HttpsToken -> secret.isNotBlank()
                    GitAuthKind.SshKey -> sshKeyPath.isNotBlank()
                    GitAuthKind.AuthorOnly -> gitName.isNotBlank() || gitEmail.isNotBlank()
                }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton("Cancel", onDismiss, style = PillStyle.Plain)
                PillButton(
                    "Save account",
                    {
                        val cleanedHost = normalizeHost(host, provider)
                        val cleanLabel = label.trim().ifBlank {
                            if (username.isNotBlank()) "${username.trim()} · ${provider.label}"
                            else gitName.trim()
                        }
                        onSaved(
                            GitAccount(
                                id = initial?.id ?: ("git-" + UUID.randomUUID().toString().take(8)),
                                label = cleanLabel,
                                provider = provider,
                                host = cleanedHost,
                                authKind = authKind,
                                username = username.trim(),
                                secret = if (authKind == GitAuthKind.HttpsToken) secret.trim() else "",
                                sshKeyPath = if (authKind == GitAuthKind.SshKey) sshKeyPath else "",
                                sshPublicKey = if (authKind == GitAuthKind.SshKey) sshPublicKey else "",
                                gitName = gitName.trim(),
                                gitEmail = gitEmail.trim(),
                                isDefault = isDefault,
                            )
                        )
                    },
                    style = PillStyle.Primary,
                    enabled = canSave,
                )
            }
        }
    }
}
