package com.legion.orion.rebuild

import android.app.*
import android.content.Intent
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*
import org.json.JSONObject

/** Exercise the actual controller in a new QA project. Approval is simulated only for
 * the constants in this instrumentation, never for external model output. */
internal fun Instrumentation.runDeskWorkFixture(owner: Boolean = false) {
    val report = Bundle()
    val store = ShellStore.get(targetContext)
    var step = "startup"
    val result = runCatching {
        check(targetContext.packageName == "com.legion.orion.rebuild.honorqa")
        val original = store.state.value
        check(original.jobs.none { it.active } && original.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking(Dispatchers.Main) {
            suspend fun waitFor(test: () -> Boolean) {
                withTimeout(25000) { while (!test()) delay(120) }
            }
            waitFor { host.liveDesktopAvailable?.invoke() == true && host.hasWindowFocus() && host.desktopModel?.state?.value?.ready == true }
            val model = checkNotNull(host.desktopModel)
            val gate = LiveVisionGate { 0L }
            gate.focus(true)
            gate.select(Vision.Screen)
            val capture = requireNotNull(gate.capture)
            capture.report(FrameState.Queued, byteArrayOf(1))
            val desk = LiveDesktop(host, if (owner) null else capture)
            val controller = DeskController(host, desk, trusted = owner)
            val project = "LiveQA" + System.currentTimeMillis()
            report.putString("testFolder", project)
            suspend fun perform(r: DeskRequest, approve: Boolean = true): JSONObject = coroutineScope {
                step = r.action
                val answer = async { controller.perform(LiveCommand(r.action, request = r)) { true } }
                while (!answer.isCompleted) {
                    controller.review?.let {
                        check(!owner || r.action in setOf("click","trash_file","cancel_task","android_panel","close","bash") ||
                            (r.action == "terminal" && !OwnerAccess.automatic(r)))
                        it.answer.complete(approve)
                    }
                    delay(50)
                }
                answer.await().also {
                    check(it.optBoolean("ok") == approve) { it.optString("error") }
                    report.putString(if (approve) step else "cancel", "passed")
                }
            }
            try {
                delay(800)
                val buttons = perform(DeskRequest("inspect")).getJSONArray("buttons")
                report.putInt("buttonCount", buttons.length())
                val choices = mapOf("Files" to WindowType.Files, "Settings" to WindowType.Settings,
                    "Editor" to WindowType.Editor, "Git" to WindowType.Git)
                val available = deskButtons(host.window.decorView)
                val choice = choices.entries.firstOrNull { (name, _) -> available.count { it.label == name } == 1 }
                if (choice != null) {
                    perform(DeskRequest("click", text = choice.key))
                    waitFor { store.state.value.activeWindow?.type == choice.value }
                    report.putString("clickedApp", choice.key)
                }
                perform(DeskRequest("create_project", project))
                val folder = model.state.value.projects.single { it.name == project }.root
                val file = folder.resolve("probe.txt")
                val create = DeskRequest("create_file", project, "probe.txt", "alpha")
                if (!owner) {
                    perform(create, approve = false)
                    check(!file.exists())
                } else {
                    val beforeFocus = store.state.value.activeId
                    val device = perform(DeskRequest("resources")).getJSONObject("device")
                    check(device.getInt("cores") > 0 && device.getInt("batteryPercent") in 0..100)
                    report.putString("thermal", device.optString("thermal"))
                    report.putString("batteryC", device.optString("batteryC"))
                    check(perform(DeskRequest("linux_apps")).has("apps"))
                    perform(DeskRequest("android_panel", text = "wifi"), approve = false)
                    val focused = perform(DeskRequest("inspect")).getString("active")
                    perform(DeskRequest("close", window = focused), approve = false)
                    check(perform(DeskRequest("native", project, text = "workspace.status")).getString("details").contains(project))
                    perform(DeskRequest("terminal", project, text = "printf blocked > forbidden.txt"), false)
                    check(!folder.resolve("forbidden.txt").exists())
                    suspend fun finish(result: JSONObject): JSONObject {
                        var reply = result
                        withTimeout(25000) {
                            while (reply.optBoolean("active")) reply = perform(DeskRequest("result", text = reply.getString("task")))
                        }
                        check(reply.getBoolean("success"))
                        return reply
                    }
                    val script = finish(perform(DeskRequest("bash", project, text = "value=orionQA\nprintf %s \"\$value\"")))
                    check(script.getString("output").contains("orionQA"))
                    val command = finish(perform(DeskRequest("terminal", project, text = "orionctl system.status")))
                    step = "orionctl device"
                    check(command.getString("output").contains("availableMiB"))
                    val mcp = """printf '%s\n' '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}' '{"jsonrpc":"2.0","method":"notifications/initialized"}' '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"orion_resources","arguments":{}}}' | orionctl mcp"""
                    val answer = finish(perform(DeskRequest("terminal", project, text = mcp)))
                    step = "mcp device"
                    check(answer.getString("output").contains("availableMiB"))
                    val slow = perform(DeskRequest("terminal", project, text = "sleep 5 && printf first"))
                    check(slow.getBoolean("active"))
                    val quick = finish(perform(DeskRequest("terminal", project, text = "printf second")))
                    check("second" in quick.getString("output") && "first" in finish(slow).getString("output"))
                    check(store.state.value.activeId == beforeFocus)
                    check(perform(DeskRequest("history")).getJSONArray("events").length() > 0)
                    report.putString("owner", "CLI, MCP, background, parallel, history verified")
                }
                perform(create)
                check(file.readText() == "alpha")
                val found = perform(DeskRequest("search", project, text = "probe"))
                check(found.getJSONArray("matches").getString(0) == "probe.txt")
                perform(DeskRequest("replace_file", project, "probe.txt", "beta"))
                check(perform(DeskRequest("read_file", project, "probe.txt")).getString("text") == "beta")
                perform(DeskRequest("trash_file", project, "probe.txt"))
                check(!file.exists() && folder.resolve(".orion-trash").listFiles()!!.any { it.readText() == "beta" })
                perform(DeskRequest("terminal", project, text = "printf orion_ok > terminal.txt"))
                step = "terminal result"
                waitFor { folder.resolve("terminal.txt").let { it.isFile && it.readText() == "orion_ok" } }
                report.putString("ubuntu", "verified")
                perform(DeskRequest("open_file", project, "terminal.txt"))
                waitFor { model.state.value.sessions.values.any { it.document?.text == "orion_ok" } }
                perform(DeskRequest("browser", text = "http://127.0.0.1:19098/orion-qa"))
                check(store.state.value.activeWindow?.ui?.get("url") == "http://127.0.0.1:19098/orion-qa")
                delay(500)
                val delegated = perform(DeskRequest("delegate", project, text =
                    "Read only terminal.txt in this current folder. Reply with exactly its contents. No changes.", agent = "codex"))
                step = "codex reply"
                val id = if (owner) store.state.value.windows.single { it.open && it.projectId ==
                    model.state.value.projects.first { p -> p.name == project }.id && it.type == WindowType.Agent }.id
                    else checkNotNull(store.state.value.activeId)
                withTimeout(70000) {
                    while (model.chat(id)?.state?.value?.items?.filterIsInstance<AgentText>()
                            ?.any { !it.thought && "orion_ok" in it.text } != true) delay(300)
                }
                waitFor { model.chat(id)?.state?.value?.working == false && store.state.value.jobs.none { it.active } }
                if (owner) {
                    val receipt = perform(DeskRequest("result", text = delegated.getString("task")))
                    check("orion_ok" in receipt.getString("output"))
                    check(store.state.value.activeWindow?.type == WindowType.Browser)
                    report.putString("backgroundAgentResult", "verified")
                    step = "follow-up"
                    val follow = perform(DeskRequest("follow_up", text = "Reply exactly ORIONSECOND. No tools.", task = delegated.getString("task")))
                    check(follow.getString("task") != delegated.getString("task"))
                    var next = follow
                    withTimeout(50000) {
                        while (next.optBoolean("active")) next = perform(DeskRequest("result", text = follow.getString("task")))
                    }
                    check("ORIONSECOND" in next.getString("output"))
                    check(store.state.value.activeWindow?.type == WindowType.Browser)
                    check(!perform(DeskRequest("result", text = delegated.getString("task"))).has("output"))
                    report.putString("followUp", "same background conversation verified")
                }
                report.putString("agentReply", "verified")
                val frame = model.chat(id)?.state?.value
                report.putString("model", frame?.settings?.find { it.id == "model" }?.current)
                report.putString("effort", frame?.settings?.find { it.id == "effort" }?.current)
                check(report.getString("model") == "gpt-6.2-sol" && report.getString("effort") == "high")
            } finally {
                controller.revoke()
                if (store.state.value.jobs.none { it.active }) {
                    val added = store.state.value.windows.filter { w -> w.open && original.windows.none { it.id == w.id } }
                    store.windows.closeMany(added.map { it.id }.toSet())
                    store.windows.minimizeAll()
                    // Instrumentation.finish can kill the app before the queued snapshot is saved.
                    val expected = original.windows.filter { it.open }.map { it.id }.toSet()
                    expected.firstOrNull()?.let { store.checkpointWindow(it) }
                    withContext(Dispatchers.IO) {
                        val disk = ShellPersistence(targetContext)
                        waitFor {
                            val saved = disk.load()
                            saved.jobs.none { it.active } && saved.windows.filter { it.open }.map { it.id }.toSet() == expected
                        }
                        // Wait for the synchronous preferences write even if the in-memory values already changed.
                        check(targetContext.getSharedPreferences("orion-shell", android.content.Context.MODE_PRIVATE)
                            .edit().commit())
                    }
                    report.putString("cleanup", "verified")
                }
            }
        }
    }
    result.exceptionOrNull()?.let {
        report.putString("failure", step + " " + it.javaClass.simpleName + " line " +
            it.stackTrace.firstOrNull { f -> f.fileName == "DeskWorkFixture.kt" }?.lineNumber)
    }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
