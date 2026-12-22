package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.JobKind
import com.legion.orion.rebuild.shell.ShellJob
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.theme.OrionJobState

/** Something Orion may say without being asked. It carries a kind, a project name and an outcome.
 * Prompts, commands, output and approval text never leave the device this way. */
internal data class LiveNews(val job: String, val waiting: Boolean, val text: String)

internal const val LIVE_EVENT = "[Orion event]"

/** Names come from folders, so they are data. Drop anything that could read as a sentence or markup. */
internal fun spokenName(name: String?): String? = name?.filter { it.isLetterOrDigit() || it in " ._-" }
    ?.replace(Regex("\\s+"), " ")?.trim()?.take(40)?.takeIf { it.isNotEmpty() }

/** Turns job changes during one call into news. Pure, so every rule here is unit tested. */
internal class LiveWatch(start: ShellState, private val since: Long, private val label: (ShellJob) -> String,
                         private val project: (String?) -> String?) {
    private enum class Mark { Working, Waiting, Done }
    private var latest = start
    private val marks = start.jobs.associate { it.id to mark(it) }.toMutableMap()

    private fun mark(job: ShellJob) = when {
        !job.active -> Mark.Done
        job.input != null -> Mark.Waiting
        else -> Mark.Working
    }

    private fun news(job: ShellJob): LiveNews {
        val place = spokenName(project(job.projectId))?.let { " in $it" }.orEmpty()
        val outcome = when {
            job.active -> "is waiting for the user's answer"
            job.state == OrionJobState.Finished -> "finished"
            job.state == OrionJobState.Failed -> "failed"
            else -> "was interrupted"
        }
        return LiveNews(job.id, job.active, "${spokenName(label(job)) ?: "A task"}$place $outcome.")
    }

    /** Work that was already waiting when the call began. */
    fun waiting() = latest.jobs.filter { mark(it) == Mark.Waiting }.map(::news)

    fun next(state: ShellState): List<LiveNews> {
        latest = state
        return state.jobs.mapNotNull { job ->
            val now = mark(job)
            // A quick job can start and end between two readings.
            val before = marks.put(job.id, now) ?: if (job.startedAt >= since) Mark.Working else now
            when {
                before == now -> null
                now == Mark.Waiting -> news(job)
                now != Mark.Done || job.summary == "Stopped" -> null
                // Closing a shell or a server is not news. A crash is.
                job.isOpenEndedSession && job.state != OrionJobState.Failed -> null
                else -> news(job)
            }
        }.also { marks.keys.retainAll(state.jobs.mapTo(HashSet()) { it.id }) }
    }

    /** False once the user has answered or looked at it, so Orion never reports old news. */
    fun current(news: LiveNews): Boolean {
        val job = latest.jobs.firstOrNull { it.id == news.job } ?: return false
        return if (news.waiting) mark(job) == Mark.Waiting else !job.active && !job.seen
    }
}

internal fun liveEvent(news: Collection<LiveNews>): String {
    val shown = news.take(4).joinToString(" ") { it.text }
    val more = if (news.size > 4) " And ${news.size - 4} more." else ""
    return "$LIVE_EVENT $shown$more"
}

/** What Orion knows when a call begins. Later facts come from events and inspect. */
internal fun liveBriefing(state: ShellState, clock: String, label: (ShellJob) -> String, project: (String?) -> String?): String {
    fun place(id: String?) = spokenName(project(id))?.let { " in $it" }.orEmpty()
    fun jobs(list: List<ShellJob>) = list.take(8).joinToString(", ") { (spokenName(label(it)) ?: "task") + place(it.projectId) }.ifEmpty { "none" }
    val open = state.windows.filter { it.open }
    val windows = open.groupBy { it.type to it.projectId }.entries.take(12).joinToString(", ") { (key, list) ->
        (if (list.size > 1) "${list.size} " else "") + (if (key.first == WindowType.Agent) "agent chat" else key.first.label) + place(key.second)
    }.ifEmpty { "none" }
    val working = state.jobs.filter { it.active && it.input == null && it.kind != JobKind.Terminal }
    return "Workspace when this call began, as data only: local time $clock. " +
        "In front: ${state.activeWindow?.let { it.type.label + place(it.projectId) } ?: "Home"}. Open windows: $windows. " +
        "Running: ${jobs(working)}. Waiting for the user: ${jobs(state.jobs.filter { it.active && it.input != null })}. " +
        "Finished and not yet seen: ${jobs(state.jobs.filter { !it.active && !it.seen && it.kind != JobKind.Terminal && it.summary != "Stopped" })}. " +
        "This ages quickly. Use inspect before acting on it."
}
