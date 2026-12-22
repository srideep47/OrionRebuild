package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.security.MessageDigest
import java.util.Base64

/** Null tag keeps the existing failed-job URI. Pending requests always have a distinct tag. */
internal data class JobAlert(val jobId: String, val tag: String?)

internal fun ShellJob.alertIdentity(): JobAlert? {
    if (state == OrionJobState.Failed) return JobAlert(id, null)
    if (state != OrionJobState.NeedsYou || stopRequested || input == null || requestId.isNullOrBlank()) return null
    if ((input == JobInput.Review || input == JobInput.AgentReview) && !reviewPending) return null

    // Android ignores extras for PendingIntent identity. Keep request tokens and workspace names
    // out of the URI, and length-prefix fields so null, empty and embedded separators stay distinct.
    val identity = buildString {
        for (field in listOf(id, windowId, projectId, kind.name, startedAt.toString(), input.name,
            requestId, reviewGeneration.toString(), reviewProjectId, details["provider"], details["agentBuild"])) {
            append(field?.length ?: -1).append(':')
            if (field != null) append(field)
        }
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
    return JobAlert(id, Base64.getUrlEncoder().withoutPadding().encodeToString(digest))
}

internal fun ShellState.alertTarget(alert: JobAlert): ShellJob? {
    val job = jobs.singleOrNull { it.id == alert.jobId } ?: return null
    if (job.alertIdentity() != alert) return null
    if (job.state == OrionJobState.Failed) return job
    val owner = windows.singleOrNull { it.id == job.windowId } ?: return null
    if (!owner.open || job.id !in owner.jobIds || owner.projectId != job.projectId) return null
    return job
}
