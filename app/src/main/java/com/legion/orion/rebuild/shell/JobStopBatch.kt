package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState

/** No progress strings, commands, transcripts or cancellation handles enter the review. */
internal data class JobStopTarget(
    val id: String, val window: String, val project: String?, val kind: JobKind,
    val started: Long, val state: OrionJobState, val input: JobInput?,
    val request: String?, val generation: Long, val stopping: Boolean,
)

internal class JobStopBatch(val targets: List<JobStopTarget>) {
    fun currentIn(shell: ShellState): Boolean = targets == shell.reviewJobStops().targets
}

internal fun ShellJob.reviewIdentity() = JobStopTarget(
    id, windowId, projectId, kind, startedAt, state, input, requestId, reviewGeneration, stopRequested,
)

internal fun ShellState.reviewJobStops() = JobStopBatch(jobs.mapNotNull {
    if (!it.active || it.stopRequested) null else it.reviewIdentity()
})
