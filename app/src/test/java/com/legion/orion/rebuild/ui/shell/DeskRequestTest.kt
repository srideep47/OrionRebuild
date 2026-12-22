package com.legion.orion.rebuild.ui.shell

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import java.nio.file.Files

class DeskRequestTest {
    @Test fun ownerCommandsAreExplicitAndBounded() {
        fun auto(command: String) = OwnerAccess.automatic(DeskRequest("terminal", text = command))
        listOf("pwd", "orionctl system.status", "./gradlew test", "npm run build", "git status", "pytest -q").forEach {
            assertTrue(it, auto(it))
        }
        listOf("pwd; rm x", "pwd\nls", "git push", "cat .env", "curl example.com", "pwd > x", "env", "sh",
            "orionctl android.install app.apk", "python3 -c 'print(1)'").forEach { assertFalse(it, auto(it)) }
        listOf("click", "trash_file", "cancel_task", "terminal_input", "unknown").forEach {
            assertFalse(OwnerAccess.automatic(DeskRequest(it)))
        }
        assertFalse(OwnerAccess.automatic(DeskRequest("delegate", text = "Please delete it")))
        assertTrue(OwnerAccess.automatic(DeskRequest("delegate", text = "Check the tests")))
    }

    @Test fun statusHandlesRejectGuessedShellAndExtraFields() {
        fun parse(action: String, text: String) = DeskRequest.decode(JSONObject().put("action", action).put("text", text))
        assertNull(parse("native", "android.install"))
        assertNull(parse("native", "shell"))
        assertNull(parse("native", "workspace.status;pwd"))
        assertNotNull(parse("native", "workspace.status"))
        assertNull(parse("result", "../../.ssh"))
        assertNull(parse("cancel_task", "t0"))
        assertNotNull(parse("result", "t6"))
        assertNull(parse("resources", "secret"))
        assertEquals("ok\n[Redacted]\nend", ownerExcerpt("ok\npassword=abc\nend"))
        assertEquals(4000, ownerExcerpt("a".repeat(8000)).length)
    }

    @Test fun reviewBoundariesAreValidatedBeforeDispatch() {
        fun decode(name: String, text: String) =
            DeskRequest.decode(JSONObject().put("action", name).put("text", text))
        assertNull(decode("android_panel", "intent://example"))
        assertNotNull(decode("android_panel", "wifi"))
        val script = requireNotNull(decode("bash", "a=1\nprintf ok"))
        assertFalse(OwnerAccess.automatic(script))
        assertNull(decode("follow_up", "go"))
        assertNull(DeskRequest.decode(JSONObject("""{"action":"close","window":"root"}""")))
        assertFalse(OwnerAccess.automatic(DeskRequest("replace_file", text = "")))
        assertFalse(OwnerAccess.automatic(DeskRequest("follow_up", task = "t1", text = "Push to git")))
        assertTrue(OwnerAccess.automatic(DeskRequest("follow_up", task = "t1", text = "Run the UI tests")))
    }

    @Test fun rejectSurpriseFieldsAndControls() {
        fun parse(args: String) = DeskRequest.decode(JSONObject(args))
        assertNull(parse("""{"action":"inspect","path":"secret"}"""))
        assertNull(parse("""{"action":"delegate","agent":"unknown","text":"x"}"""))
        assertNull(parse("""{"action":"terminal","text":"echo a\nrm b"}"""))
        assertNull(parse("""{"action":"click","text":"x","pixels":5}"""))
        assertNull(parse("""{"action":"adjust","direction":"wider","window":"w2","pixels":-1}"""))
        assertEquals(1, parse("""{"action":"adjust","direction":"wider","window":"w2","pixels":1}""")?.pixels)
        assertEquals("a\nb", parse("""{"action":"create_file","path":"readme","text":"a\nb"}""")?.text)
    }

    @Test fun filesStayInProjectAndSkipSecrets() {
        val root = Files.createTempDirectory("orion-control").toFile().canonicalFile
        try {
            listOf("../x", "/etc/passwd", ".git/config", ".ssh/key", ".env", "a/../x", "top/.hidden", "key.pem")
                .forEach { assertTrue(it, runCatching { deskFile(root, it) }.isFailure) }
            val doc = root.resolve("demo.md").apply { writeText("ok") }
            root.resolve(".env").writeText("hidden")
            assertEquals(doc, deskFile(root, "demo.md"))
            assertEquals(listOf("demo.md"), deskSearch(root, "e"))
        } finally { root.deleteRecursively() }
    }

    @Test fun revokedWhileReviewingCannotAct() = runBlocking<Unit> {
        val control = LiveControl()
        val gate = CompletableDeferred<Unit>()
        var changed = false
        control.enableInteractive { cmd, valid ->
            assertEquals("terminal", cmd.request?.action)
            gate.await()
            if (valid()) changed = true
            liveDenied("cancelled")
        }
        control.typed()
        val params = JSONObject().put("action", "terminal").put("text", "pwd")
        val dispatch = control.receive(JSONArray().put(JSONObject().put("id","1").put("name","orion_workspace").put("args",params)))
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { dispatch() }
        control.cancel(JSONArray().put("1"))
        gate.complete(Unit)
        assertNull(waiting.await())
        assertFalse(changed)
    }
}
