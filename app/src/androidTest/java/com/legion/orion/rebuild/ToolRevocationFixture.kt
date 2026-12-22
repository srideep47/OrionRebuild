package com.legion.orion.rebuild

import android.os.Bundle
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import kotlin.system.measureTimeMillis

/** The synthetic server repeats the same tool ID. No approval is granted to a live request. */
internal suspend fun exerciseToolRevocation(
    config: CustomAgentConfig, history: AgentTranscriptStore, tools: OrionWorkspaceTools,
    requests: List<String>, report: Bundle,
) = coroutineScope {
    val available = MutableStateFlow(true)
    val client = CustomModelSession("synthetic", history, tools, available) { available.value }
    client.restore()
    client.turn(config, "baseline", false)
    val baseline = listOf("baseline", "partial")
    fun unchanged(prompt: String) {
        val state = client.state.value
        check(!state.busy && state.pending == null && state.retryPrompt == prompt)
        check(state.items.map { it.messageText() } == baseline)
        check(history.read("synthetic").map { it.messageText() } == baseline)
    }
    for (prompt in listOf("disabled", "stalled")) {
        val elapsed = measureTimeMillis {
            val failure = runCatching {
                withTimeout(3000) { client.turn(config, prompt, false, onReview = { error("Unexpected review") }) }
            }.exceptionOrNull()
            check(failure is IllegalStateException && failure.message.orEmpty().contains("disabled workspace tools")) {
                "Failed to reject $prompt tool response promptly: $failure"
            }
        }
        report.putLong(prompt + "Ms", elapsed)
        unchanged(prompt)
    }
    var opened = 0
    var closed = 0
    val review: () -> () -> Unit = {
        opened++
        val finish: () -> Unit = { closed++ }
        finish
    }
    val first = async { runCatching { client.turn(config, "review", true, onReview = review) } }
    val old = client.state.first { it.pending != null }.pending!!
    available.value = false
    val failure = withTimeout(2500) { first.await().exceptionOrNull() }
    check(failure?.message.orEmpty().contains("Workspace changed"))
    unchanged("review")
    check(opened == 1 && closed == 1 && requests.size == 4)
    available.value = true
    val retry = async { client.turn(config, "review", true, onReview = review) }
    val fresh = client.state.first { it.pending != null }.pending!!
    check(old.id == fresh.id && old !== fresh)
    client.respond(old, true)
    yield()
    check(client.state.value.pending === fresh && requests.size == 5)
    client.respond(fresh, false)
    retry.await()
    check(opened == 2 && closed == 2)
    check(requests.size == 6 && requests.none { it.contains("fixture-value") })
    requests.forEachIndexed { index, raw ->
        val request = JSONObject(raw)
        check(request.has("tools") == (index >= 3))
        val messages = request.getJSONArray("messages")
        val roles = (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
        check(roles.count { it == "tool" } == if (index == 5) 1 else 0)
    }
    check(requests.last().contains("did not authorize"))
    check(history.read("synthetic").map { it.messageText() } == baseline + listOf("review", "partial"))
    report.putString("revocation", "Two blocked, pending review revoked, stale approval ignored, retry denied, history intact")
}
