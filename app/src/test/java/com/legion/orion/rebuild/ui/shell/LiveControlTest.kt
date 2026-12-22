package com.legion.orion.rebuild.ui.shell

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveControlTest {
    private var clock = 0L
    private val control = LiveControl { clock }
    private val ran = mutableListOf<LiveCommand>()
    private fun enable() = control.enable {
        ran += it
        JSONObject().put("ok", true)
    }
    private fun call(id: String, args: String = """{"action":"home"}""", name: String = LIVE_TOOL) =
        JSONObject().put("id", id).put("name", name).put("args", JSONObject(args))
    private fun receive(id: String) = control.receive(JSONArray().put(call(id)))
    private fun replies(message: String?) = JSONObject(requireNotNull(message))
        .getJSONObject("toolResponse").getJSONArray("functionResponses")
    private fun ok(message: String?) = replies(message).getJSONObject(0).getJSONObject("response").getBoolean("ok")

    @Test fun manualResumeAdvertisesStateOnlyOnNewInput() = runBlocking<Unit> {
        val prompt = "Show Orion Home"
        assertTrue(control.typed(prompt).startsWith("[Current Orion control: off."))
        val previous = receive("blocked")
        enable()
        assertFalse(ok(previous()))
        assertFalse(ok(receive("no-replay")()))
        val current = control.typed(prompt)
        assertTrue(current.startsWith("[Current Orion control: enabled."))
        assertTrue(current.endsWith("\n$prompt"))
        assertTrue(ok(receive("fresh")()))
        assertEquals(1, ran.size)
    }

    @Test fun requiresCurrentGrantAndFreshSpokenTurn() = runBlocking<Unit> {
        val early = receive("a")
        enable()
        assertFalse(ok(receive("b")()))
        control.signal()
        control.heard()
        assertFalse(ok(early()))
        val pending = receive("c")
        control.disable()
        enable()
        control.signal()
        control.heard()
        assertFalse(ok(pending()))
        clock = 15001
        assertFalse(ok(receive("d")()))
        control.signal()
        control.heard()
        val interrupted = receive("e")
        control.finishTurn()
        assertFalse(ok(interrupted()))
        assertTrue(ran.isEmpty())
    }

    @Test fun toolBeforeTranscriptWaitsForSameTurnOnly() = runBlocking<Unit> {
        enable()
        control.heard()
        assertFalse(ok(receive("noMic")()))
        control.signal()
        val delayed = receive("delayed")
        control.heard()
        assertTrue(ok(delayed()))
        control.finishTurn()
        control.signal()
        val stale = receive("stale")
        control.finishTurn()
        control.signal()
        control.heard()
        assertFalse(ok(stale()))
        assertEquals(1, ran.size)
    }

    @Test fun serverSpeechCompletionKeepsOnlyExistingReviewAlive() = runBlocking<Unit> {
        enable()
        control.typed()
        val reviewed = receive("review")
        control.completeTurn()
        assertTrue(ok(reviewed()))
        assertFalse(ok(receive("unexpected")()))
        control.typed()
        val stale = receive("old")
        control.completeTurn()
        control.typed()
        assertFalse(ok(stale()))
        control.finishTurn()
        assertEquals(1, ran.size)
    }

    @Test fun aClosedTurnCanFetchOnlyItsOwnBoundedReadReceipt() = runBlocking<Unit> {
        control.enable { cmd ->
            JSONObject().put("ok", true).apply { if (cmd.action == "terminal") put("task", "t1") }
        }
        fun tool(id: String, action: String, text: String) = control.receive(JSONArray().put(
            call(id, JSONObject().put("action", action).put("text", text).toString(), "orion_workspace")))
        control.typed()
        assertTrue(ok(tool("start", "terminal", "pwd")()))
        control.completeTurn()
        clock = 25_000
        assertTrue(ok(tool("reply", "result", "t1")()))
        assertFalse(ok(tool("wrong", "result", "t2")()))
        assertFalse(ok(tool("destructive", "cancel_task", "t1")()))
        assertFalse(ok(tool("more", "terminal", "pwd")()))
        clock = 61_000
        assertFalse(ok(tool("late", "result", "t1")()))
        control.typed()
        assertTrue(ok(tool("start2", "terminal", "pwd")()))
        control.completeTurn()
        val queued = tool("stale", "result", "t1")
        control.disable()
        enable()
        assertFalse(ok(queued()))
    }

    @Test fun aLateTranscriptReleasesOnlyItsOwnWaitingCall() = runBlocking {
        enable()
        control.signal()
        val original = receive("pending")
        val call = async(start = CoroutineStart.UNDISPATCHED) {
            original.awaitSpeech()
            original()
        }
        assertFalse(call.isCompleted)
        control.heard()
        assertTrue(ok(withTimeout(1000) { call.await() }))
        control.finishTurn()
        control.signal()
        val abandoned = receive("pending2")
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            abandoned.awaitSpeech()
            abandoned()
        }
        assertFalse(old.isCompleted)
        control.disable()
        enable()
        control.signal()
        control.heard()
        assertFalse(ok(withTimeout(1000) { old.await() }))
        assertEquals(1, ran.size)
    }

    @Test fun cancellationAndRedeliveryDoNotReplayActions() = runBlocking<Unit> {
        enable()
        control.signal()
        control.heard()
        val dispatch = control.receive(JSONArray().put(call("a")).put(call("b")))
        control.cancel(JSONArray().put("a"))
        val response = replies(dispatch())
        assertEquals(1, response.length())
        assertEquals("b", response.getJSONObject(0).getString("id"))
        assertEquals(LIVE_TOOL, response.getJSONObject(0).getString("name"))
        assertNull(dispatch())
        assertNull(receive("b")())
        assertNull(receive("a")())
        assertEquals(listOf(LiveCommand("home")), ran)
    }

    @Test fun unsafeOrExtraArgumentsNeverReachTheDesktop() = runBlocking<Unit> {
        enable()
        control.signal()
        control.heard()
        val invalid = JSONArray()
            .put(call("a", """{"action":"open","app":"android_shell"}"""))
            .put(call("b", """{"action":"open","app":"files","path":"secret"}"""))
            .put(call("c", """{"action":"split","window":"w1","partner":"w1"}"""))
            .put(call("d", """{"action":"focus","window":1}"""))
            .put(call("e", name = "shell"))
            .put(call("f", """{"action":"approve"}"""))
        val results = replies(control.receive(invalid)())
        assertEquals(6, results.length())
        repeat(6) { assertFalse(results.getJSONObject(it).getJSONObject("response").getBoolean("ok")) }
        assertTrue(ran.isEmpty())
    }

    @Test fun boundedPerTurnWithValidatedBatchAndKnownAppSchema() = runBlocking<Unit> {
        val setup = JSONObject(LiveWire.setup).getJSONObject("setup")
        val tool = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
        assertEquals(LIVE_TOOL, tool.getString("name"))
        val apps = tool.getJSONObject("parameters").getJSONObject("properties").getJSONObject("app").getJSONArray("enum")
        assertEquals(liveApps.keys, (0 until apps.length()).map(apps::getString).toSet())
        enable()
        control.signal()
        control.heard()
        assertTrue(runCatching { control.receive(JSONArray().put(call("a")).put(call("a"))) }.isFailure)
        assertTrue(runCatching { control.receive(JSONArray().put(call("b")).put(JSONObject())) }.isFailure)
        repeat(6) { assertTrue(ok(receive("cmd$it")())) }
        assertFalse(ok(receive("over")()))
        control.finishTurn()
        control.signal()
        control.heard()
        assertTrue(ok(receive("next")()))
    }

    @Test fun onlyRecentScreenUploadsAllowControl() = runBlocking<Unit> {
        val gate = LiveVisionGate { clock }
        gate.focus(true)
        gate.select(Vision.Screen)
        val capture = requireNotNull(gate.capture)
        assertFalse(capture.freshScreen())
        capture.report(FrameState.Queued, byteArrayOf(1))
        assertTrue(capture.freshScreen())
        clock = 7001
        assertFalse(capture.freshScreen())
        capture.report(FrameState.Queued, byteArrayOf(2))
        gate.focus(false)
        gate.focus(true)
        assertFalse(capture.freshScreen())
        assertFalse(requireNotNull(gate.capture).freshScreen())
        gate.select(Vision.Front)
        requireNotNull(gate.capture).apply {
            report(FrameState.Queued, byteArrayOf(1))
            assertFalse(freshScreen())
        }
    }
}
