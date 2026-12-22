package com.legion.orion.rebuild

import android.os.Bundle
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.system.measureTimeMillis

internal fun edgeReplies(partial: String, complete: String): List<String> {
    val stop = """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""" + "\r\n\r\n"
    val batch = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"orion_read_file","arguments":"{\"path\":\"note.txt\"}"}},{"index":1,"id":"b","function":{"name":"orion_read_file","arguments":"{"}}]},"finish_reason":"tool_calls"}]}"""
    return listOf(
        partial.replace("partial", "Orbit \uD83D\uDE80") + stop,
        partial,
        partial + stop.replace("stop", "length"),
        partial + "data: {broken\n\n",
        complete.replace("partial", "bad~byte"),
        batch + "\n\n",
        partial,
        complete.replace("partial", "Recovered"),
    )
}

internal suspend fun exerciseStreamEdges(
    config: CustomAgentConfig, client: CustomModelSession, history: AgentTranscriptStore,
    requests: List<String>, report: Bundle,
) = coroutineScope {
    client.restore()
    val elapsed = measureTimeMillis {
        withTimeout(3000) { client.turn(config, "start", false) }
    }
    report.putLong("finishMs", elapsed)
    val baseline = listOf("start", "Orbit \uD83D\uDE80")
    fun verify(prompt: String?) {
        val state = client.state.value
        check(!state.busy && state.pending == null && state.partial.isEmpty() && state.retryPrompt == prompt)
        check(state.items.map { it.messageText() } == baseline)
        check(history.read("synthetic").map { it.messageText() } == baseline)
    }
    verify(null)
    var reviews = 0
    for (prompt in listOf("early EOF", "truncated", "invalid JSON", "invalid UTF", "partial tools")) {
        val failure = runCatching {
            client.turn(config, prompt, prompt == "partial tools", onReview = {
                reviews++
                error("Partial batch reached review")
            })
        }.exceptionOrNull()
        check(failure is IllegalStateException && reviews == 0) { "Unexpected outcome for $prompt" }
        verify(prompt)
    }
    val pending = launch { client.turn(config, "retry", false) }
    withTimeout(3000) { client.state.first { it.partial == "partial" } }
    val cancel = measureTimeMillis { pending.cancelAndJoin() }
    report.putLong("cancelMs", cancel)
    check(cancel < 3000)
    verify("retry")
    client.turn(config, "retry", false)
    check(requests.size == 8 && requests.none { it.contains("fixture-value") })
    check(history.read("synthetic").map { it.messageText() } == baseline + listOf("retry", "Recovered"))
    report.putString("edges", "Split UTF, final marker, five failures, cancellation and retry verified")
}
