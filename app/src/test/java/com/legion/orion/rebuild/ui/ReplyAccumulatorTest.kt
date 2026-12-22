package com.legion.orion.rebuild.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReplyAccumulatorTest {
    private fun event(choice: String) = JSONObject("""{"choices":[$choice]}""")

    @Test fun disabledToolsRejectTheFirstCallFragmentOrToolFinish() {
        for (choice in listOf(
            """{"delta":{"tool_calls":[{"index":0}]}}""",
            """{"message":{"tool_calls":[{}]}}""",
            """{"finish_reason":"tool_calls"}""",
        )) {
            val failure = runCatching { ReplyAccumulator(false).consume(event(choice)) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message.orEmpty().contains("disabled workspace tools"))
        }
    }

    @Test fun emptyToolListsStillAllowOrdinaryText() {
        val reply = ReplyAccumulator(false)
        reply.consume(event("""{"delta":{"content":"Hello","tool_calls":[]}}"""))
        reply.consume(event("""{"delta":{"content":" again","tool_calls":null},"finish_reason":"stop"}"""))
        assertEquals("Hello again", reply.result().text)
        assertTrue(reply.result().calls.isEmpty())
    }

    @Test fun enabledToolsStillAcceptFragmentedRequests() {
        val reply = ReplyAccumulator(true)
        reply.consume(event("""{"delta":{"tool_calls":[{"index":0,"id":"1","function":{"name":"read","arguments":"{"}}]}}"""))
        reply.consume(event("""{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]},"finish_reason":"tool_calls"}"""))
        val call = reply.result().calls.single()
        assertEquals("{}", call.arguments)
        assertEquals("read", call.name)
    }

    private fun fragment(id: String, name: String, args: String, index: Int = 0) =
        event("""{"delta":{"tool_calls":[{"index":$index,"id":"$id","function":{"name":"$name","arguments":"$args"}}]}}""")

    @Test fun partialOrAmbiguousBatchesCannotExposeTheFirstTool() {
        for (bad in listOf("{", "[]", "{}{}", "{} extra", "")) {
            val reply = ReplyAccumulator(true)
            reply.consume(fragment("one", "read", "{}"))
            reply.consume(fragment("two", "read", bad, 1))
            assertTrue(runCatching { reply.result() }.exceptionOrNull() is IllegalStateException)
        }
        val duplicate = ReplyAccumulator(true)
        duplicate.consume(fragment("one", "read", "{}"))
        duplicate.consume(fragment("one", "read", "{}", 1))
        assertTrue(runCatching { duplicate.result() }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun toolIdentityCannotChangeWhileArgumentsStream() {
        for ((id, name) in listOf("two" to "read", "one" to "write")) {
            val reply = ReplyAccumulator(true)
            reply.consume(fragment("one", "read", "{"))
            assertTrue(runCatching { reply.consume(fragment(id, name, "}")) }.isFailure)
        }
    }

    @Test fun finalToolMarkerWithoutCallsDoesNotTurnPartialTextIntoAnAnswer() {
        val reply = ReplyAccumulator(true)
        reply.consume(event("""{"delta":{"content":"Working"},"finish_reason":"tool_calls"}"""))
        assertTrue(reply.finished)
        assertTrue(runCatching { reply.result() }.isFailure)
    }
}
