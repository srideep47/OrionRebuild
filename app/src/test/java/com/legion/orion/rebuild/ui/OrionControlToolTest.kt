package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.ui.shell.AppControl
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OrionControlToolTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun commands(vararg lines: String) = JSONObject().put("commands", JSONArray(lines.toList()))

    @Test fun `several commands run in order and stop at the first failure`() = runBlocking {
        val ran = mutableListOf<String>()
        val tools = OrionWorkspaceTools(tmp.root, control = { line ->
            ran += line
            check(line != "open nothing") { "Unknown app" }
            JSONObject().put("ok", true)
        }) { error("No command") }
        assertTrue(tools.control(commands("orionctl app projects", "open codex Shop")).first)
        assertEquals(listOf("projects", "open codex Shop"), ran)
        ran.clear()
        val (ok, text) = tools.control(commands("open nothing", "home"))
        assertFalse(ok)
        assertEquals(listOf("open nothing"), ran)
        assertTrue(text.contains("Unknown app") && text.contains("\"notRun\":1"))
    }

    @Test fun `ordinary projects have no control tool`() {
        val tools = OrionWorkspaceTools(tmp.root) { error("No command") }
        assertThrows(IllegalStateException::class.java) { runBlocking { tools.control(commands("status")) } }
        assertFalse(OrionWorkspaceTools.specifications().toString().contains("\"name\":\"orion\""))
    }

    @Test fun `steps say what was done`() {
        fun argv(vararg words: String) = JSONObject().put("argv", JSONArray(words.toList()))
        assertEquals("Open codex Shop", OrionWorkspaceTools.stepTitle(OrionWorkspaceTools.EXECUTE, argv("orionctl", "app", "open", "codex", "Shop")))
        assertEquals("npm test", OrionWorkspaceTools.stepTitle(OrionWorkspaceTools.EXECUTE, argv("npm", "test")))
        assertEquals("Projects, then Session start codex Shop fix it", OrionWorkspaceTools.stepTitle(OrionWorkspaceTools.CONTROL, commands("projects", "session.start codex Shop fix it")))
        assertNull(OrionWorkspaceTools.stepTitle("other", null))
    }

    @Test fun `an approval reads like a typed command`() {
        assertEquals("python3 -B -m unittest -v", OrionWorkspaceTools.readable(listOf("python3", "-B", "-m", "unittest", "-v")))
        assertEquals("bash -c 'echo '\\''hi'\\''; ls'", OrionWorkspaceTools.readable(listOf("bash", "-c", "echo 'hi'; ls")))
        assertEquals("printf ''", OrionWorkspaceTools.readable(listOf("printf", "")))
    }

    @Test fun `the tool describes every command`() {
        val spec = OrionWorkspaceTools.controlSpecification(AppControl.lines()).getString("description")
        assertTrue(AppControl.commands.all { it.name in spec && it.about in spec })
    }
}
