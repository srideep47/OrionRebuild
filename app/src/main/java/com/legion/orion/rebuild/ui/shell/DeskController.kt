package com.legion.orion.rebuild.ui.shell

import androidx.compose.runtime.*
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.workspace.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.StandardOpenOption

internal class DeskReview(val title: String, val details: String) {
    val answer = CompletableDeferred<Boolean>()
    val expiresAt = android.os.SystemClock.elapsedRealtime() + 45_000L
    fun remainingMs() = (expiresAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
}

/** Owned by one Live grant. Work is dispatched on Main, filesystem operations on IO.
 * A review approves exactly one immutable operation and never transfers to a new turn. */
internal class DeskController(private val host: MainActivity, val desktop: LiveDesktop, private val trusted: Boolean = false) {
    private val store = ShellStore.get(host)
    private val model get() = checkNotNull(host.desktopModel)
    var review by mutableStateOf<DeskReview?>(null)
        private set
    private val tasks by lazy { OwnerTasks(store, model) }
    val progress get() = tasks.progress
    fun told(job: String) = tasks.told(job)
    private val journal by lazy { host.getSharedPreferences("owner-receipts", android.content.Context.MODE_PRIVATE) }
    private var running = false
    private var revoked = false

    fun revoke() {
        revoked = true
        review?.answer?.complete(false)
        review = null
    }

    suspend fun perform(command: LiveCommand, current: () -> Boolean): JSONObject {
        if (running) return liveDenied("Finish the current action first")
        // Phone commands work in other apps and make their own checks: unlocked, allowed app, not stopped.
        val outside = trusted && command.request?.let { it.action == "app" && it.text.trimStart().startsWith("phone.") } == true &&
            com.legion.orion.rebuild.device.OrionDeviceService.active != null
        fun valid() = !revoked && current() && (outside || desktop.available())
        if (!outside && desktop.waitingForFrame()) withTimeoutOrNull(1800) {
            while (!revoked && current() && desktop.waitingForFrame()) delay(80)
        }
        if (!valid()) return liveDenied(desktop.blockReason() ?: "Request expired")
        val request = command.request
        running = true
        return try {
            if (request == null) desktop.perform(command) else execute(request, ::valid)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            liveDenied("Action unavailable. Check the project, file, window or agent before retrying.")
        } finally {
            running = false
            review = null
        }.also { response ->
            if (trusted && command.action !in setOf("history", "result", "job_status", "list", "inspect")) {
                // Keep only operation, time and dispatch outcome. No prompts, commands, paths or tool responses.
                val recent = receipts()
                while (recent.length() >= 32) recent.remove(0)
                recent.put(JSONObject().put("timeMs", System.currentTimeMillis()).put("action", command.action)
                    .put("accepted", response.optBoolean("ok")))
                journal.edit().putString("recent", recent.toString()).apply()
            }
        }
    }

    private fun receipts() = runCatching { JSONArray(journal.getString("recent", "[]") ?: "[]") }.getOrDefault(JSONArray())

    private suspend fun confirm(title: String, detail: String, valid: () -> Boolean): Boolean {
        if (!valid()) return false
        val ticket = DeskReview(title, detail)
        review = ticket
        val approved = withTimeoutOrNull(ticket.remainingMs()) {
            while (!ticket.answer.isCompleted && valid()) delay(100)
            ticket.answer.isCompleted && ticket.answer.await()
        }
        review = null
        return approved == true && ticket.remainingMs() > 0 && valid()
    }

    private fun ok(message: String) = JSONObject().put("ok", true).put("message", message)
    private fun declined() = liveDenied("Not approved or workspace changed. Do not retry.")

    private suspend fun delegated(window: ShellWindow, prompt: String, valid: () -> Boolean): JSONObject {
        val older = window.jobIds.toSet()
        val job = withTimeoutOrNull(3000) {
            store.state.first { s -> s.jobs.any { it.windowId == window.id && it.kind == JobKind.Agent && it.id !in older } }
                .jobs.first { it.windowId == window.id && it.kind == JobKind.Agent && it.id !in older }
        } ?: return ok("Sent. Check Activity for the reply. Do not resend.")
        if (!valid()) return liveDenied("Check Activity. Do not resend.")
        return tasks.result(tasks.track(job, prompt), 0, valid)
    }

    private suspend fun execute(r: DeskRequest, valid: () -> Boolean): JSONObject {
        val shell = store.state.value
        val active = shell.activeWindow
        val state = model.state.value
        val manager = store.windows
        val drive = state.projects.find { it.id == DRIVE_ID }
        val root = host.window.decorView
        fun unchanged() = valid() && store.state.value.navigationVersion == shell.navigationVersion
        val folders by lazy { model.driveFolders() }
        suspend fun permit(title: String, detail: String, check: () -> Boolean): Boolean =
            if (trusted && OwnerAccess.automatic(r)) check() else confirm(title, detail, check)
        when (r.action) {
            "app" -> {
                if (!trusted) return liveDenied("Turn on full control for Orion first")
                val control = model.appControl ?: return liveDenied("Desktop unavailable")
                return try { control.run(AppControl.words(r.text), request = this) { !revoked } }
                catch (e: IllegalStateException) { liveDenied(e.message ?: "Could not do that") }
                catch (e: IllegalArgumentException) { liveDenied(e.message ?: "Could not do that") }
            }
            "web" -> {
                if (!trusted) return liveDenied("Turn on full control for Orion first")
                val browser = model.agentBrowser ?: return liveDenied("Desktop unavailable")
                val words = AppControl.words(r.text)
                val home = model.createFolder(ASSISTANT_FOLDER) ?: return liveDenied("Orion drive unavailable")
                val args = JSONObject().put("reference", words.firstOrNull().orEmpty())
                when (words.firstOrNull()) {
                    "click" -> args.put("ref", words.getOrNull(1).orEmpty())
                    "type" -> args.put("ref", words.getOrNull(1).orEmpty()).put("text", words.drop(2).filter { it != "--enter" }.joinToString(" "))
                        .put("enter", "--enter" in words)
                    "open" -> args.put("text", words.getOrNull(1).orEmpty()).put("show", true)
                    "read", "back", "forward", "reload", "scroll", "wait", "show" -> args.put("text", words.drop(1).joinToString(" "))
                    else -> return liveDenied("Use open, read, click, type, scroll, wait, back, forward, reload or show")
                }
                return try { browser.handle(home, args) { error("Not available by voice") }.put("ok", true) }
                catch (e: IllegalStateException) { liveDenied(e.message ?: "The page did not respond") }
                catch (e: IllegalArgumentException) { liveDenied(e.message ?: "The page did not respond") }
            }
            "resources" -> {
                val reading = withContext(Dispatchers.IO) { WorkspaceCommands.resources(host, shell) }
                return ok("Checked system resources").put("device", reading)
            }
            "history" -> return if (trusted) ok("Recent operations").put("events", receipts())
                else liveDenied("History is private to owner mode")
            "result" -> return if (trusted) tasks.result(r.text, 18000, valid)
                else liveDenied("Open Activity for output")
            "follow_up" -> {
                if (!trusted) return liveDenied("A live owner session is required")
                val w = tasks.followTarget(r.task) ?: return liveDenied("The agent is busy or this conversation has changed.")
                val client = model.chat(w.id) ?: return declined()
                if (!permit("Continue agent conversation?", "${w.title} · ${r.task}\n\n${r.text}", ::unchanged))
                    return declined()
                if (model.chat(w.id) !== client || tasks.followTarget(r.task) != w) return declined()
                if (client.state.value.agent == Agent.Codex && !client.preferOrionModel()) return liveDenied(ORION_MODEL_MISSING)
                if (!client.acceptDraft(r.text)) return declined()
                return delegated(w, r.text, valid)
            }
            "close" -> {
                val w = desktop.window(r.window) ?: return liveDenied("List windows first")
                fun safe() = unchanged() && desktop.window(r.window) == w &&
                    store.state.value.jobs.none { it.windowId == w.id && it.active } &&
                    store.state.value.unsavedEditors(setOf(w.id), model.state.value.sessions).isEmpty()
                if (!safe()) return liveDenied("Finish jobs and save edits first.")
                if (!confirm("Close window?", w.title, ::safe)) return declined()
                manager.close(w.id)
                return ok("Closed ${w.type.label}")
            }
            "linux_apps" -> return ok("Checked Linux launchers").put("apps",
                JSONArray(model.linuxApps.value.map { it.name }.distinct().take(80)))
            "launch_linux" -> {
                val app = model.linuxApps.value.singleOrNull { it.name.equals(r.text, true) }
                    ?: return liveDenied("Choose one exact launcher from linux_apps.")
                if (!confirm("Launch Linux app?", app.name, ::unchanged) || app !in model.linuxApps.value) return declined()
                model.openLinuxApp(app)
                return ok("Requested ${app.name}")
            }
            "android_panel" -> {
                val intent = devicePanel(host.packageName, r.text) ?: return liveDenied("Unsupported Android panel")
                if (!confirm("Leave Orion and end Live?", "Open Android · ${r.text}", ::unchanged)) return declined()
                host.startActivity(intent)
                return ok("Requested Android panel")
            }
            "cancel_task" -> {
                if (!trusted || !confirm("Stop this job?", r.text, valid)) return declined()
                return if (tasks.stop(r.text)) ok("Requested stop") else liveDenied("Task is no longer running")
            }
            "inspect", "job_status" -> {
                val jobs = JSONArray()
                for (job in shell.jobs.sortedByDescending { it.updatedAt }.take(16)) {
                    jobs.put(JSONObject().put("kind", job.kind.name).put("state", job.state.name)
                        .put("needsInput", job.input != null).put("focused", job.windowId == shell.activeId))
                }
                val result = desktop.perform(LiveCommand("list")).put("jobs", jobs)
                    .put("trustedOwner", trusted).put("navigationRevision", shell.navigationVersion)
                    .put("tasks", tasks.list())
                if (r.action == "inspect") {
                    val session = state.sessions[active?.id]
                    val page = active?.let { host.deskPage?.invoke(it.id) }
                    result.put("pageHost", page?.url?.let { android.net.Uri.parse(it).host })
                        .put("pageLoading", page != null && page.progress < 100)
                        .put("hasBack", page?.canGoBack() == true).put("hasForward", page?.canGoForward() == true)
                        .put("workspaceWindows", shell.windows.count { it.open && it.projectId == active?.projectId })
                    result.put("buttons", JSONArray(deskButtons(root).map { it.label }.distinct()))
                        .put("workspaceReady", state.ready)
                        .put("project", state.projects.firstOrNull { it.id == active?.projectId }?.name)
                        .put("unsavedDocuments", session?.openDocuments?.count { it.isDirty } ?: 0)
                        .put("terminalRunning", session?.terminal?.isRunning == true)
                        .put("agentBusy", active?.let { model.chat(it.id)?.state?.value?.working } == true)
                }
                return result
            }
            "projects" -> {
                val names = withContext(Dispatchers.IO) { folders.filter { n -> n.split('/').all(::safeDeskName) } }
                return ok("Checked projects").put("projects", JSONArray((names +
                    state.projects.filter { it.id != DRIVE_ID }.map { it.name }).distinct().take(80)))
            }
            "adjust" -> {
                val w = desktop.window(r.window) ?: return liveDenied("List windows first")
                val controls = model.windowControls ?: return liveDenied("Desktop unavailable")
                val result = controls.adjustLive(w, r.direction, r.pixels)
                return if (result) ok("Adjusted by ${r.pixels} px")
                    else liveDenied("Placement unverified. Check Desk layout and use a visible floating window.")
            }
            "page" -> {
                val window = active?.takeIf { it.type == WindowType.Browser || it.type == WindowType.Preview }
                    ?: return liveDenied("Focus a browser tab")
                val page = host.deskPage?.invoke(window.id) ?: return liveDenied("Wait for the page to load")
                val url = page.url ?: return liveDenied("No active page")
                if (r.text in listOf("back","forward","reload") &&
                    !permit("Browser · ${r.text}?", android.net.Uri.parse(url).host.orEmpty(), ::unchanged)) return declined()
                if (!unchanged() || page.url != url || host.deskPage?.invoke(window.id) !== page) return declined()
                when (r.text) {
                    "back" -> if (page.canGoBack()) page.goBack() else return liveDenied("No previous page")
                    "forward" -> if (page.canGoForward()) page.goForward() else return liveDenied("No next page")
                    "reload" -> page.reload()
                    "up" -> page.pageUp(false)
                    "down" -> page.pageDown(false)
                    else -> return liveDenied("Unsupported browser action")
                }
                return ok("Browser · ${r.text}")
            }
            "terminal_input" -> {
                val window = active?.takeIf { it.type == WindowType.Terminal && it.ui["deskCommand"] == null }
                    ?: return liveDenied("Focus an interactive Ubuntu terminal")
                val term = state.sessions[window.id]?.terminal?.takeIf { it.isRunning }
                    ?: return liveDenied("No running terminal")
                if (shell.jobs.none { it.active && it.windowId == window.id && it.details["shell"] == "ubuntu" })
                    return liveDenied("Only an interactive Ubuntu shell accepts input")
                val sequence = term.outputSequence()
                if (!confirm("Send line and press Enter?", "Current terminal · ${window.title}\n\n${r.text}\n\nCheck the visible prompt before sending.", ::unchanged)) return declined()
                if (!term.isRunning || term.outputSequence() != sequence ||
                    model.state.value.sessions[window.id]?.terminal !== term) return liveDenied("Terminal changed")
                term.send(r.text + "\r")
                return ok("Sent one line to the foreground terminal")
            }
            "browser" -> {
                val url = PreviewPolicy.address(r.text) ?: return liveDenied("Use HTTPS or a local preview address")
                if (!permit("Open in Orion Browser?", url, ::unchanged)) return declined()
                manager.open(WindowType.Browser, null, initialUi = mapOf("url" to url))
                return ok("Opened Browser. Check the page for load status.")
            }
            "click" -> {
                fun target() = deskButtons(root).singleOrNull { it.label.equals(r.text, true) }
                val btn = target() ?: return liveDenied("Choose a unique visible Orion button from inspect")
                if (!confirm("Press this button?", "${active?.type?.label ?: "Home"}  ·  ${btn.label}", ::unchanged))
                    return declined()
                val fresh = target()
                if (fresh == null || fresh.id != btn.id || fresh.bounds != btn.bounds) return declined()
                return if (fresh.invoke()) ok("Pressed ${btn.label}") else liveDenied("Button unavailable")
            }
            "create_project" -> {
                if (drive == null || !safeDeskName(r.project)) return liveDenied("Choose a simple project name")
                val rel = "Projects/${r.project}"
                if (!permit("Create project folder?", rel, ::unchanged)) return declined()
                withContext(Dispatchers.IO) {
                    val dest = deskFile(drive.root, rel)
                    Files.createDirectories(dest.parentFile!!.toPath())
                    Files.createDirectory(dest.toPath())
                }
                val project = model.openFolder(rel)
                manager.open(WindowType.Files, project.id)
                return ok("Created $rel")
            }
        }

        val project = if (trusted && r.project.isBlank() && active?.projectId == null &&
            r.action in setOf("terminal", "bash", "delegate")) {
            val path = "Projects/Orion Assistant"
            if (drive == null || !unchanged()) return declined()
            withContext(Dispatchers.IO) { deskFile(drive.root, path) }
            if (!unchanged()) return declined()
            model.createFolder(path)
        } else if (r.project.isBlank()) state.projects.find { it.id == active?.projectId }
        else {
            val matches = state.projects.filter { it.id != DRIVE_ID && (it.name.equals(r.project, true) ||
                it.id == FOLDER_PREFIX + r.project) }
            val paths = withContext(Dispatchers.IO) {
                folders.filter { it == r.project || it.substringAfterLast('/').equals(r.project, true) }
            }
            val choices = (matches.map { it.id } + paths.map { FOLDER_PREFIX + it }).distinct()
            if (choices.size != 1) return liveDenied("Choose an unambiguous project path from projects")
            matches.singleOrNull() ?: paths.singleOrNull()?.let { path ->
                require(drive != null && unchanged())
                withContext(Dispatchers.IO) { require(deskFile(drive.root, path).isDirectory) }
                model.openFolder(path)
            }
        }
        if (project == null || project.id == DRIVE_ID || !unchanged())
            return liveDenied("Choose a project first. Use projects to look up a name.")
        val label = if (project.id.startsWith(FOLDER_PREFIX)) project.id.removePrefix(FOLDER_PREFIX) else project.name
        val base = project.root
        withContext(Dispatchers.IO) {
            require(base.isDirectory && base.canonicalFile == base.absoluteFile)
            if (project.id.startsWith(FOLDER_PREFIX)) require(drive != null && deskFile(drive.root, label) == base)
        }
        fun sameProject() = unchanged() && project in model.state.value.projects
        if (!sameProject()) return declined()
        when (r.action) {
            "open_project" -> {
                manager.open(WindowType.Files, project.id)
                return ok("Opened $label")
            }
            "native" -> {
                if ((!trusted || r.text == "blender.inspect") && !confirm("Run project operation?",
                        "$label · ${r.text}", ::sameProject)) return declined()
                if (!sameProject()) return declined()
                val details = model.liveProjectQuery(project, r.text)
                val jobId = details.optString("job")
                val job = store.state.value.jobs.firstOrNull { it.id == jobId && it.projectId == project.id }
                if (trusted && job != null) return tasks.result(tasks.track(job), 0, valid)
                return if (valid()) ok("Ran ${r.text}").put("details", ownerExcerpt(details.toString())) else declined()
            }
            "terminal", "bash" -> {
                if (!permit("Run in a new Ubuntu terminal?", "$label\n\n${r.text}\n\nCommands can access the Orion drive and network. Output can go to Gemini.", ::sameProject))
                    return declined()
                val id = model.runDeskCommand(project, r.text, background = trusted) ?: return liveDenied("Command could not start")
                if (!trusted) return ok("Started Ubuntu command in $label. Check job_status.")
                val job = store.state.value.jobs.single { it.id == id }
                return tasks.result(tasks.track(job), 2200, valid).put("project", label)
            }
            "delegate" -> {
                val agent = liveAgents.getValue(r.agent)
                if (!permit("Send to ${agent.label}?", "$label · New chat\n\n${r.text}", ::sameProject)) return declined()
                val ui = mapOf("provider" to agent.name, "view" to "chat")
                val w = manager.open(WindowType.Agent, project.id, agent.label, background = trusted,
                    initialUi = if (trusted) ui + ("min" to "1") else ui)
                model.startChat(w, agent)
                var unavailable = false
                val sent = withTimeoutOrNull(30000) {
                    val client = snapshotFlow { model.chat(w.id) }.first { it != null }!!
                    val frame = client.state.first { it.connected || it.ended }
                    if (!valid() || model.chat(w.id) !== client || !frame.connected || frame.ended || frame.working ||
                        frame.configuring || (!trusted && store.state.value.activeId != w.id) ||
                        store.state.value.agentHandoffTarget(w, agent) == null) false
                    else {
                        unavailable = agent == Agent.Codex && !client.preferOrionModel()
                        !unavailable && client.acceptDraft(r.text)
                    }
                }
                if (unavailable) return liveDenied(ORION_MODEL_MISSING)
                if (trusted && sent == true) return delegated(w, r.text, valid)
                return if (sent == true) ok("Sent to ${agent.label} in $label. Work has not finished yet.")
                    else liveDenied("Opened ${agent.label} but did not confirm delivery. Check sign-in and the chat.")
            }
            "files", "search" -> {
                val names = withContext(Dispatchers.IO) {
                    if (r.action == "search") deskSearch(base, r.text)
                    else {
                        val dir = if (r.path.isEmpty() || r.path == ".") base else deskFile(base, r.path)
                        Files.newDirectoryStream(dir.toPath()).use { entries ->
                            entries.asSequence().take(500).filter { safeDeskName(it.fileName.toString()) && !Files.isSymbolicLink(it) }
                                .take(60).map { it.fileName.toString() + if (Files.isDirectory(it)) "/" else "" }.toList()
                        }
                    }
                }
                if (!sameProject()) return declined()
                return ok("Checked $label").put("matches", JSONArray(names)).put("bounded", true)
            }
        }
        val file = withContext(Dispatchers.IO) { deskFile(base, r.path) }
        val destination = "$label / ${r.path}"
        if (r.action == "open_file") {
            if (!sameProject() || !file.isFile) return liveDenied("File is unavailable")
            val editor = manager.open(WindowType.Editor, project.id)
            model.openFileInEditor(r.path, editor)
            return ok("Requested $destination in Editor")
        }
        val heading = when (r.action) {
            "read_file" -> "Share up to 6,000 characters with Gemini?"
            "create_file" -> "Create file?"
            "replace_file" -> "Replace entire file?"
            "trash_file" -> "Move file to Trash?"
            else -> return liveDenied("Unknown action")
        }
        if (r.action != "create_file" && !file.isFile) return liveDenied("File is unavailable")
        val stamp = file.lastModified() to file.length()
        if (!permit(heading, destination + if (r.text.isEmpty()) "" else "\n\n" + r.text, ::sameProject)) return declined()
        if (r.action != "read_file" && model.state.value.sessions.values.any { s ->
                s.openDocuments.any { it.file == file || (it.file == null && it.relativePath == r.path) }
            }) return liveDenied("Close this file in Editor before changing it.")
        val result = withContext(Dispatchers.IO) {
            check(deskFile(base, r.path) == file && stamp == (file.lastModified() to file.length()))
            val tools = OrionWorkspaceTools(base) { error("No command here") }
            val params = JSONObject().put("path", r.path)
            when (r.action) {
                "read_file" -> {
                    val text = tools.fileOperation(OrionWorkspaceTools.READ, params, false)
                    ok("Read ${r.path}").put("text", if (trusted) ownerExcerpt(text.take(4000)) else text.take(6000))
                }
                "create_file" -> {
                    Files.write(file.toPath(), r.text.toByteArray(), StandardOpenOption.CREATE_NEW)
                    ok("Created ${r.path}")
                }
                "replace_file" -> {
                    check(file.isFile)
                    tools.fileOperation(OrionWorkspaceTools.WRITE, params.put("content", r.text), true)
                    ok("Replaced ${r.path}")
                }
                else -> {
                    check(file.isFile && !Files.isSymbolicLink(base.resolve(Projects.TRASH_DIR).toPath()))
                    Projects(host.applicationContext).moveToTrash(project, r.path)
                    ok("Moved ${r.path} to Trash")
                }
            }
        }
        if (r.action != "read_file") store.state.value.windows.filter {
            it.open && it.projectId == project.id && it.type == WindowType.Files
        }.forEach { model.refreshFiles(it) }
        return result
    }
}
