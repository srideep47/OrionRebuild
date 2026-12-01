package com.legion.orion.rebuild.ui

import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatConfigTest {
    @Test fun sessionOptionsSelectHaikuOnlyForQaClaudeAndIsolateSourceGrokLeader() {
        val qa = "com.legion.orion.rebuild.honorqa"
        val regular = "com.legion.orion.rebuild"
        assertEquals(listOf("--model", "haiku"), Agent.Claude.sessionOptions(qa))
        assertTrue(Agent.Claude.sessionOptions(regular).isEmpty())
        for (packageName in listOf(qa, regular)) {
            assertTrue(Agent.Grok.sessionOptions(packageName).isEmpty())
            assertEquals(listOf("--no-auto-update", "--leader-socket", "/tmp/orion-grok-src.sock"),
                Agent.Grok.sessionOptions(packageName, sourceBuild = true))
            assertTrue(Agent.Codex.sessionOptions(packageName, sourceBuild = true).isEmpty())
        }
    }

    private fun options(level: String) = JSONArray("""[
        {"id":"model","name":"Model","category":"model","type":"select","currentValue":"gemini-4-hydrogen",
         "options":[{"value":"gemini-4-hydrogen","name":"Gemini 4 Hydrogen"}]},
        {"id":"thought_level","name":"Thinking Level","category":"thought_level","type":"select","currentValue":"$level",
         "options":[{"value":"high","name":"High"},{"value":"xhigh","name":"Extra"},
                    {"value":"low","name":"Low"},{"value":"medium","name":"Medium"}]}
    ]""")

    private fun newSession() = JSONObject().put("sessionId", "test-session").put("models", JSONObject("""
        {"currentModelId":"gemini-4-hydrogen-high","availableModels":[
            {"modelId":"gemini-4-hydrogen-xhigh","name":"Gemini 4 Hydrogen (XHigh)"},
            {"modelId":"gemini-4-hydrogen-medium","name":"Gemini 4 Hydrogen (Medium)"},
            {"modelId":"gemini-4-hydrogen-high","name":"Gemini 4 Hydrogen (High)"},
            {"modelId":"gemini-4-hydrogen-low","name":"Gemini 4 Hydrogen (Low)"}]}
    """))

    @Test fun prefersConfirmedThinkingLevelOverLegacyModelOrdering() {
        val connected = connect(newSession().put("configOptions", options("high"))) { request ->
            assertEquals("session/set_config_option", request.getString("method"))
            assertEquals("thought_level", request.getJSONObject("params").getString("configId"))
            assertEquals("low", request.getJSONObject("params").getString("value"))
            JSONObject().put("result", JSONObject().put("configOptions", options("low")))
        }
        assertEquals("Gemini 4 Hydrogen", connected.model)
        assertEquals("Low", connected.effort)
    }

    @Test fun unsuccessfulOrMissingAcknowledgementKeepsLastReportedEffort() {
        val created = newSession().put("configOptions", options("high"))
        for (response in listOf(JSONObject().put("error", JSONObject().put("message", "Unavailable")),
            JSONObject().put("result", JSONObject()))) {
            val connected = connect(created) { response }
            assertEquals("High", connected.effort)
        }
    }

    @Test fun legacyCatalogAlsoSelectsLowRegardlessOfItsPosition() {
        val connected = connect(newSession()) { request ->
            assertEquals("session/set_model", request.getString("method"))
            assertEquals("gemini-4-hydrogen-low", request.getJSONObject("params").getString("modelId"))
            JSONObject().put("result", JSONObject())
        }
        assertEquals("Gemini 4 Hydrogen (Low)", connected.model)
    }

    private fun connect(created: JSONObject, configure: (JSONObject) -> JSONObject): AgentChatState {
        val output = PipedInputStream(16_384)
        val server = PipedOutputStream(output)
        val process = object : Process() {
            private val input = object : ByteArrayOutputStream() {
                override fun flush() {
                    val request = JSONObject(toString("UTF-8"))
                    reset()
                    val reply = when (request.getString("method")) {
                        "initialize" -> JSONObject().put("result", JSONObject().put("protocolVersion", 1))
                        "session/new" -> JSONObject().put("result", created)
                        else -> configure(request)
                    }
                    reply.put("jsonrpc", "2.0").put("id", request.getInt("id"))
                    server.write((reply.toString() + "\n").toByteArray())
                    server.flush()
                }
            }
            override fun getOutputStream() = input
            override fun getInputStream() = output
            override fun getErrorStream() = byteArrayOf().inputStream()
            override fun waitFor() = 0
            override fun exitValue() = 0
            override fun destroy() = server.close()
        }
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) = Unit
            override fun turnEnded(summary: String, failed: Boolean) = Unit
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) = Unit
            override fun permissionSettled() = Unit
        }
        val chat = AcpChat(Agent.Antigravity, CoroutineScope(Dispatchers.Default), "/workspaces/test", { process }, events)
        return try {
            runBlocking { withTimeout(5_000) { chat.start().join() } }
            chat.state.value.also { assertTrue(it.items.toString(), it.connected) }
        } finally { chat.close() }
    }
}
