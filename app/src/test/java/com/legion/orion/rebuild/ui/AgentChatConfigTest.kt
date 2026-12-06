package com.legion.orion.rebuild.ui

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    @Test fun closingAcpProcessDoesNotCrashItsBlockedReaders() = runBlocking {
        val reading = CountDownLatch(2)
        val destroyed = CountDownLatch(1)
        val readers = ConcurrentLinkedQueue<Thread>()
        val uncaught = ConcurrentLinkedQueue<Throwable>()
        fun pipe() = object : InputStream() {
            override fun read(): Int {
                val thread = Thread.currentThread()
                thread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error -> uncaught.add(error) }
                readers.add(thread)
                reading.countDown()
                check(destroyed.await(5, TimeUnit.SECONDS))
                throw InterruptedIOException("read interrupted by close() on another thread")
            }
        }
        val process = object : Process() {
            private val stdin = ByteArrayOutputStream()
            private val stdout = pipe()
            private val stderr = pipe()
            override fun getOutputStream() = stdin
            override fun getInputStream() = stdout
            override fun getErrorStream() = stderr
            override fun waitFor() = 0
            override fun exitValue() = 0
            override fun destroy() = destroyed.countDown()
        }
        val chat = AcpChat(Agent.Grok, this, "/workspace", { process }, object : ChatEvents {
            override fun turnStarted(summary: String) = Unit
            override fun turnEnded(summary: String, failed: Boolean) = Unit
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) = Unit
            override fun permissionSettled() = Unit
        })
        val connection = chat.start()
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
        } finally {
            chat.close()
        }
        withTimeout(5_000) { connection.join() }
        readers.forEach { thread ->
            thread.join(5_000)
            assertTrue("${thread.name} did not stop", !thread.isAlive)
        }
        assertTrue(uncaught.toString(), uncaught.isEmpty())
    }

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

    @Test fun acpBypassOptionAutoApprovesToolPermissionRequests() {
        val output = PipedInputStream(16_384)
        val server = PipedOutputStream(output)
        val replies = java.util.concurrent.LinkedBlockingQueue<JSONObject>()
        val process = object : Process() {
            private val input = object : ByteArrayOutputStream() {
                override fun flush() {
                    val raw = toString("UTF-8")
                    reset()
                    raw.lineSequence().filter(String::isNotBlank).forEach { line ->
                        val msg = JSONObject(line)
                        val method = msg.optString("method")
                        if (method.isEmpty()) {
                            replies.add(msg)
                        } else {
                            val reply = when (method) {
                                "initialize" -> JSONObject().put("result", JSONObject().put("protocolVersion", 1))
                                "session/new" -> JSONObject().put("result", JSONObject().put("sessionId", "s1"))
                                else -> JSONObject().put("result", JSONObject())
                            }
                            reply.put("jsonrpc", "2.0").put("id", msg.getInt("id"))
                            server.write((reply.toString() + "\n").toByteArray())
                            server.flush()
                        }
                    }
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
        val chat = AcpChat(Agent.Gemini, CoroutineScope(Dispatchers.Default), "/workspaces/test", { process }, events)
        try {
            runBlocking { withTimeout(5_000) { chat.start().join() } }
            assertEquals("ask", chat.state.value.settings.first { it.category == "mode" }.current)
            chat.setOption("orion-bypass", "bypass")
            assertEquals("bypass", chat.state.value.settings.first { it.category == "mode" }.current)

            val perm = JSONObject("""{"jsonrpc":"2.0","id":99,"method":"session/request_permission","params":{"toolCall":{"title":"Run ls"},"options":[{"optionId":"opt_always","name":"Allow always","kind":"allow_always"},{"optionId":"opt_deny","name":"Deny","kind":"reject_once"}]}}""")
            server.write((perm.toString() + "\n").toByteArray())
            server.flush()
            val ack = replies.poll(4, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(99, ack?.getInt("id"))
            assertEquals("opt_always", ack?.getJSONObject("result")?.getJSONObject("outcome")?.getString("optionId"))
        } finally { chat.close() }
    }
}
