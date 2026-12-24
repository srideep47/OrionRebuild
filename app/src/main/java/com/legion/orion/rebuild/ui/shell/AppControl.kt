package com.legion.orion.rebuild.ui.shell

import android.content.Intent
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.device.OrionDeviceService
import com.legion.orion.rebuild.shell.SESSION_ARCHIVED
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** One thing Orion can do. [use] is what a model reads, so it names every argument. */
internal class AppCommand(val name: String, val use: String, val about: String, val least: Int = 0, val most: Int = least)

/**
 * Everything in the app Orion's own assistant can reach, as one list of commands. Typed Orion calls it with
 * `orionctl app …`, voice calls it directly. Agents working in ordinary projects never get it.
 *
 * It asks before losing unsaved work, stopping a job, or pressing a button that sends, buys, agrees or deletes.
 * It cannot answer permission questions: those are the owner's.
 */
internal class AppControl(private val host: MainActivity, private val model: WorkspaceViewModel, private val store: ShellStore) {
    companion object {
        val commands = listOf(
            AppCommand("status", "", "What is open, running and waiting, plus battery, memory and storage"),
            AppCommand("screen", "", "Text and buttons visible in Orion now"),
            AppCommand("tap", "LABEL", "Press a visible button by its exact label", 1),
            AppCommand("windows", "", "Every open window with its ID"),
            AppCommand("open", "APP [PROJECT]", "Open an app: files, editor, terminal, browser, git, build, linux, settings, taskmanager, codex, claude, grok, antigravity. With an agent, PROJECT is chosen for the next session", 1, 2),
            AppCommand("focus", "WINDOW", "Bring a window to the front", 1),
            AppCommand("minimize", "WINDOW", "Hide a window. Its work continues", 1),
            AppCommand("maximize", "WINDOW", "Make a window fill the desktop", 1),
            AppCommand("float", "WINDOW", "Make a window movable and resizable", 1),
            AppCommand("split", "WINDOW WINDOW", "Put two windows side by side", 2),
            AppCommand("adjust", "WINDOW left|right|up|down|wider|narrower|taller|shorter PIXELS", "Move or resize a floating window exactly", 3),
            AppCommand("close", "WINDOW", "Close a window", 1),
            AppCommand("home", "", "Show the desktop"),
            AppCommand("projects", "", "All projects and folders"),
            AppCommand("project.create", "NAME", "Create a project folder", 1),
            AppCommand("project.open", "PROJECT", "Show a project's files", 1),
            AppCommand("file.list", "PROJECT [FOLDER]", "What is in a project or one of its folders", 1, 2),
            AppCommand("file.search", "PROJECT WORDS", "Find files by name", 2),
            AppCommand("file.read", "PROJECT PATH", "Read a text file", 2),
            AppCommand("file.open", "PROJECT PATH", "Open a file in the editor", 2),
            AppCommand("file.create", "PROJECT PATH TEXT", "Create a text file. Never replaces one", 3),
            AppCommand("file.trash", "PROJECT PATH", "Move a file or folder to Trash. It can be restored", 2),
            AppCommand("file.restore", "PROJECT PATH", "Bring something back from Trash", 2),
            AppCommand("browser.open", "URL", "Show a page in Orion's browser", 1),
            AppCommand("sessions", "", "Conversations with every agent"),
            AppCommand("session.start", "AGENT PROJECT MESSAGE", "Give an agent (codex, claude, grok, antigravity) a task in the background", 3),
            AppCommand("session.read", "SESSION", "The latest messages and whether it is working or waiting", 1),
            AppCommand("session.send", "SESSION MESSAGE", "Write to an existing session", 2),
            AppCommand("session.wait", "SESSION [SECONDS]", "Wait until it finishes or needs the owner", 1, 2),
            AppCommand("session.stop", "SESSION", "Stop the current turn", 1),
            AppCommand("session.rename", "SESSION NAME", "Rename a session", 2),
            AppCommand("session.pin", "SESSION", "Pin or unpin a session", 1),
            AppCommand("session.archive", "SESSION", "Put a session away. It can be reopened", 1),
            AppCommand("plan", "[GOAL | STEP | STEP…]", "Save the steps of longer work so it survives a restart. Without words: show the plan", 0, 1),
            AppCommand("plan.start", "NUMBER", "Say a step is beginning, before doing it", 1),
            AppCommand("plan.done", "NUMBER [RESULT]", "Say a step is confirmed done", 1, 2),
            AppCommand("plan.clear", "", "Forget the plan when the work is over"),
            AppCommand("jobs", "", "Running and recent work across all projects"),
            AppCommand("job.log", "JOB", "The end of a job's output", 1),
            AppCommand("job.stop", "JOB", "Stop a job", 1),
            AppCommand("run", "PROJECT COMMAND", "Run a shell command as a visible Orion job", 2),
            AppCommand("settings", "", "Orion's settings and their allowed values"),
            AppCommand("set", "SETTING VALUE", "Change a setting", 2),
            AppCommand("linux", "[NAME]", "List Linux apps, or open one", 0, 1),
            AppCommand("phone.apps", "[WORDS]", "Android apps on the phone", 0, 1),
            AppCommand("phone.open", "NAME", "Open an Android app", 1),
            AppCommand("phone.screen", "", "Read the Android app in front: its text and numbered buttons and fields"),
            AppCommand("phone.tap", "REF", "Press something from phone.screen, by reference or exact label", 1),
            AppCommand("phone.hold", "REF", "Press and hold", 1),
            AppCommand("phone.type", "REF TEXT [--enter]", "Fill in a field. --enter presses the keyboard's Enter", 2),
            AppCommand("phone.scroll", "up|down|left|right [REF]", "Scroll the main list, or the one named", 1, 2),
            AppCommand("phone.key", "back|home|recents", "Press a phone button", 1),
            AppCommand("phone.wait", "\"WORDS\" [SECONDS]", "Wait until words appear in the app in front", 1, 2),
            AppCommand("phone.picture", "", "Take a picture of the app in front, for when its text is not enough"),
            AppCommand("phone.settings", "wifi|bluetooth|battery|orion_settings", "Open a phone settings page", 1),
        )

        /** Splits a spoken or typed command line. Quotes keep words together, and the last argument takes the rest. */
        fun words(line: String): List<String> {
            val out = mutableListOf<String>()
            val word = StringBuilder()
            var quote = ' '
            var open = false
            line.trim().forEach { c ->
                when {
                    quote != ' ' && c == quote -> quote = ' '
                    quote == ' ' && (c == '"' || c == '\'' && word.isEmpty()) -> { quote = c; open = true }
                    quote == ' ' && c.isWhitespace() -> if (word.isNotEmpty() || open) { out += word.toString(); word.clear(); open = false }
                    else -> word.append(c)
                }
            }
            if (word.isNotEmpty() || open) out += word.toString()
            return out
        }

        /** The command and its arguments, or a message that says what is wrong. */
        fun parse(words: List<String>): Pair<AppCommand, List<String>> {
            val command = commands.firstOrNull { it.name == words.firstOrNull() }
                ?: throw IllegalArgumentException("Unknown command. Use one of: " + commands.joinToString(", ") { it.name })
            val given = words.drop(1)
            val args = if (command.most > 0 && given.size > command.most) given.take(command.most - 1) + given.drop(command.most - 1).joinToString(" ") else given
            require(args.size in command.least..command.most && args.none { it.isBlank() }) { "Use: ${command.name} ${command.use}".trim() }
            return command to args
        }

        fun lines() = commands.map { (it.name + " " + it.use).trim() + ": " + it.about }

        fun help() = JSONArray(commands.map { JSONObject().put("command", (it.name + " " + it.use).trim()).put("does", it.about) })
    }

    private fun ok(message: String) = JSONObject().put("ok", true).put("message", message)
    private fun window(key: String): ShellWindow {
        val open = store.state.value.windows.filter { it.open }
        val match = open.filter { it.id == key || key.length >= 6 && it.id.startsWith(key) }
        return match.singleOrNull() ?: error("No such window. Run windows.")
    }
    private fun session(key: String) = window(key).also { check(it.type == WindowType.Agent) { "That is not a conversation. Run sessions." } }
    private fun job(key: String) = store.state.value.jobs.filter { it.id == key || key.length >= 6 && it.id.startsWith(key) }.singleOrNull() ?: error("No such job. Run jobs.")
    private fun short(id: String) = id.take(8)
    private fun projectName(id: String?) = if (id == DRIVE_ID) "Orion drive" else model.state.value.projects.firstOrNull { it.id == id }?.name

    /** A project by exact name or drive path. Never a guess. */
    suspend fun project(name: String): Project {
        val known = model.state.value.projects
        val folders = withContext(Dispatchers.IO) { model.driveFolders() }
        val ids = (known.filter { it.id != DRIVE_ID && (it.id == name || it.name.equals(name, true) || it.id == FOLDER_PREFIX + name) }.map { it.id } +
            folders.filter { it == name || it.substringAfterLast('/').equals(name, true) }.map { FOLDER_PREFIX + it }).distinct()
        check(ids.isNotEmpty()) { "No project called \"$name\". Run projects." }
        check(ids.size == 1) { "Several projects match \"$name\". Use the path from projects." }
        return known.firstOrNull { it.id == ids[0] } ?: model.openFolder(ids[0].removePrefix(FOLDER_PREFIX))
    }

    private suspend fun confirm(title: String, detail: String, yes: String, allowed: () -> Boolean) {
        val questions = checkNotNull(model.agentBrowser) { "Open Orion on the phone first." }
        check(questions.confirm(title, detail, yes) && allowed()) { "The owner said no. Do not retry. Ask them what they want instead." }
    }

    /** Grows each time the owner writes to Orion. A new message is what lets Orion go on after Stop. */
    private fun ownerMessages(): Int = store.state.value.windows.filter { it.isAssistantWindow }
        .sumOf { w -> model.chat(w.id)?.state?.value?.items?.count { it is UserMessage && !it.queued } ?: 0 }

    suspend fun run(words: List<String>, request: Any? = null, allowed: () -> Boolean = { true }): JSONObject = withContext(Dispatchers.Main.immediate) {
        if (words.isEmpty() || words[0] == "help") return@withContext ok("Commands").put("commands", help())
        val (command, args) = parse(words)
        check(allowed()) { "Control is off." }
        if (command.name.startsWith("phone.") && command.name !in setOf("phone.apps", "phone.open", "phone.settings"))
            model.phone.run(command.name, args, request ?: ownerMessages(), allowed) {
                val home = checkNotNull(model.createFolder(ASSISTANT_FOLDER)) { "The Orion drive is not ready." }
                java.io.File(home.root, ".orion/phone.jpg") to ".orion/phone.jpg"
            }
        else perform(command.name, args, request, allowed)
    }

    private suspend fun perform(name: String, args: List<String>, request: Any?, allowed: () -> Boolean): JSONObject {
        val shell = store.state.value
        val manager = store.windows
        when (name) {
            "status" -> {
                val active = shell.activeWindow?.takeIf { it.ui["min"] != "1" }
                return ok(active?.let { "In front: ${it.displayTitle}" } ?: "The desktop is in front")
                    .put("openWindows", shell.windows.count { it.open })
                    .put("running", shell.jobs.count { it.active && it.input == null && !it.isOpenEndedSession })
                    .put("plan", model.plans.plan.value?.takeIf { !it.finished }?.json() ?: JSONObject.NULL)
                    .put("phoneControl", if (OrionDeviceService.active != null) "on" else "off")
                    .put("waitingForOwner", JSONArray(shell.jobs.filter { it.input != null }.take(12).map(::describe)))
                    .put("device", withContext(Dispatchers.IO) { WorkspaceCommands.resources(host, shell) })
            }
            "screen" -> {
                val root = host.window.decorView
                return ok(shell.activeWindow?.takeIf { it.ui["min"] != "1" }?.displayTitle ?: "Desktop")
                    .put("text", ownerExcerpt(screenText(root)))
                    .put("buttons", JSONArray(deskButtons(root).map { it.label }.distinct()))
            }
            "tap" -> {
                fun target() = deskButtons(host.window.decorView).filter { it.label.equals(args[0], true) }.singleOrNull()
                val button = target() ?: error("No single visible button is called \"${args[0]}\". Run screen.")
                if (BrowserRules.needsYes("orion", button.label))
                    confirm("Press \"${button.label}\"?", "Orion wants to press this for you.", "Press it", allowed)
                val now = target()
                check(now != null && now.id == button.id && allowed()) { "The screen changed. Run screen again." }
                check(now.invoke()) { "The button did not respond." }
                return ok("Pressed ${button.label}")
            }
            "windows" -> return ok("Open windows").put("windows", JSONArray(shell.windows.filter { it.open }.take(80).map { w ->
                JSONObject().put("window", short(w.id)).put("app", appFor(w).label).put("title", w.displayTitle).put("project", projectName(w.projectId))
                    .put("inFront", w.id == shell.activeId && w.ui["min"] != "1").put("minimized", w.ui["min"] == "1")
                    .put("mode", w.ui["mode"]?.takeIf { it in setOf("left", "right", "float") } ?: "max")
            }))
            "open" -> {
                val type = liveApps[args[0].lowercase()] ?: error("Unknown app. Use: " + liveApps.keys.joinToString(", "))
                val agent = liveAgents[args[0].lowercase()]
                val place = args.getOrNull(1)?.let { project(it) }
                val own = type in setOf(WindowType.Files, WindowType.Editor, WindowType.Git, WindowType.Build, WindowType.Terminal)
                val projectId = place?.id ?: if (own) DRIVE_ID else null
                val kind = if (agent != null) WindowType.AgentApp else type
                val current = shell.windows.firstOrNull { it.open && it.type == kind && (agent == null || it.ui["provider"] == agent.name) &&
                    (place == null || agent != null || it.projectId == place.id) }
                val shown = if (current != null) current.also { manager.focus(it.id) }
                    else manager.open(kind, if (agent != null) null else projectId, agent?.label ?: type.label,
                        initialUi = if (agent != null) mapOf("provider" to agent.name) else emptyMap())
                if (agent != null && place != null) manager.saveUi(shown.id, mapOf(START_PROJECT to place.id, START_AT to System.currentTimeMillis().toString()))
                return ok("Opened ${agent?.label ?: type.label}" + if (place != null) " with ${place.name} chosen" else "").put("window", short(shown.id))
            }
            "focus" -> { manager.focus(window(args[0]).id); return ok("In front") }
            "minimize" -> { manager.minimize(window(args[0]).id); return ok("Minimised") }
            "maximize", "float" -> { manager.setDesktopMode(window(args[0]), if (name == "float") "float" else "max"); return ok("Done") }
            "split" -> {
                val (left, right) = window(args[0]) to window(args[1])
                require(left.id != right.id) { "Choose two different windows." }
                manager.pairDesktop(left.id, right.id, "left")
                return ok("Side by side")
            }
            "adjust" -> {
                val pixels = args[2].toIntOrNull()?.takeIf { it in 1..100_000 } ?: error("Pixels must be a whole number.")
                require(args[1] in setOf("left", "right", "up", "down", "wider", "narrower", "taller", "shorter")) { "Unknown direction." }
                val controls = checkNotNull(model.windowControls) { "Bring Orion to the front first." }
                check(controls.adjustLive(window(args[0]), args[1], pixels)) { "Not confirmed. The window must be floating and visible. Run windows before trying again." }
                return ok("Adjusted by $pixels px")
            }
            "close" -> {
                val target = window(args[0])
                val unsaved = shell.unsavedEditors(setOf(target.id), model.state.value.sessions).isNotEmpty()
                val busy = shell.jobs.any { it.windowId == target.id && it.active && !it.isOpenEndedSession }
                if (unsaved || busy) confirm("Close ${target.displayTitle}?", if (unsaved) "It has changes that are not saved." else "Its work keeps running in the background.", "Close", allowed)
                manager.close(target.id)
                return ok("Closed")
            }
            "home" -> { manager.minimizeAll(); return ok("Showing the desktop") }
            "projects" -> {
                val folders = withContext(Dispatchers.IO) { model.driveFolders() }
                return ok("Projects").put("folders", JSONArray(folders.take(120)))
                    .put("projects", JSONArray(model.state.value.projects.filter { it.id != DRIVE_ID && !it.id.startsWith(FOLDER_PREFIX) }.map { it.name }))
            }
            "project.create" -> {
                require(safeDeskName(args[0])) { "Choose a simple project name." }
                val path = "Projects/${args[0]}"
                check(path !in withContext(Dispatchers.IO) { model.driveFolders() }) { "That project exists already." }
                checkNotNull(model.createFolder(path)) { "The folder could not be created." }
                return ok("Created $path").put("project", path)
            }
            "project.open" -> {
                val place = project(args[0])
                return ok("Opened ${place.name}").put("window", short(manager.open(WindowType.Files, place.id).id))
            }
            "file.list", "file.search" -> {
                val place = project(args[0])
                val names = withContext(Dispatchers.IO) {
                    if (name == "file.search") deskSearch(place.root, args[1])
                    else (args.getOrNull(1)?.let { deskFile(place.root, it) } ?: place.root).listFiles().orEmpty()
                        .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).take(200).map { it.name + if (it.isDirectory) "/" else "" }
                }
                return ok(if (names.isEmpty()) "Nothing there" else "${names.size} found").put("files", JSONArray(names))
            }
            "file.read" -> {
                val place = project(args[0])
                val text = withContext(Dispatchers.IO) {
                    val file = deskFile(place.root, args[1])
                    check(file.isFile) { "No such file." }
                    file.reader().use { r -> CharArray(12_000).let { String(it, 0, r.read(it).coerceAtLeast(0)) } }
                }
                check('\u0000' !in text) { "That is not a text file." }
                return ok("Read ${args[1]}").put("text", text.lineSequence().joinToString("\n") { ownerExcerpt(it) })
            }
            "file.create" -> {
                val place = project(args[0])
                withContext(Dispatchers.IO) {
                    val file = deskFile(place.root, args[1])
                    file.parentFile?.mkdirs()
                    check(file.createNewFile()) { "That file exists already. Nothing was changed." }
                    file.writeText(args[2])
                }
                refreshFiles(place.id)
                return ok("Created ${args[1]}")
            }
            "file.trash" -> {
                val place = project(args[0])
                val file = withContext(Dispatchers.IO) { deskFile(place.root, args[1]).also { check(it.exists() && it != place.root) { "No such file." } } }
                val editing = model.state.value.sessions.values.any { s -> s.openDocuments.any { it.isDirty && it.file?.startsWith(file) == true } }
                check(!editing) { "It has unsaved changes in the editor. Ask the owner first." }
                if (file.isDirectory) confirm("Move ${args[1]} to Trash?", "The whole folder in ${place.name}. It can be restored from Trash.", "Move to Trash", allowed)
                withContext(Dispatchers.IO) { com.legion.orion.rebuild.workspace.Projects(host.applicationContext).moveToTrash(place, args[1]) }
                refreshFiles(place.id)
                return ok("Moved ${args[1]} to Trash")
            }
            "file.restore" -> {
                val place = project(args[0])
                val files = com.legion.orion.rebuild.workspace.Projects(host.applicationContext)
                val kept = withContext(Dispatchers.IO) { files.listTrash(place) }
                val match = kept.filter { it == args[1] || it.substringAfter('_', it) == args[1].substringAfterLast('/') }
                check(match.isNotEmpty()) { "It is not in Trash." }
                check(match.size == 1) { "Several match. Use one of: " + match.joinToString(", ") }
                withContext(Dispatchers.IO) { files.restoreFromTrash(place, match[0], args[1].substringBeforeLast('/', "")) }
                refreshFiles(place.id)
                return ok("Restored ${args[1]}")
            }
            "browser.open" -> {
                val url = PreviewPolicy.address(args[0]) ?: error("Use an HTTPS address or a localhost URL.")
                return ok("Opened the page").put("window", short(manager.open(WindowType.Browser, null, siteName(url), initialUi = mapOf("url" to url)).id))
            }
            "plan" -> {
                val words = args.firstOrNull() ?: return model.plans.plan.value?.let { ok("${it.done} of ${it.steps.size} done").put("plan", it.json()) } ?: ok("There is no plan.")
                val parts = words.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                check(model.plans.plan.value?.finished != false) { "A plan is still open: \"${model.plans.plan.value?.goal}\". Finish it, or ask the owner before plan.clear." }
                val plan = AssistantPlan.of(parts.firstOrNull().orEmpty(), parts.drop(1), System.currentTimeMillis())
                model.plans.save(plan)
                return ok("Saved ${plan.steps.size} steps")
            }
            "plan.start", "plan.done" -> {
                val plan = checkNotNull(model.plans.plan.value) { "There is no plan." }
                val number = args[0].toIntOrNull() ?: error("Give the step's number.")
                val next = plan.mark(number, if (name == "plan.done") PlanStep.DONE else PlanStep.STARTED, args.getOrNull(1).orEmpty(), System.currentTimeMillis())
                model.plans.save(next)
                return ok(if (next.finished) "All steps are done" else "${next.done} of ${next.steps.size} done")
            }
            "plan.clear" -> { model.plans.save(null); return ok("The plan is cleared") }
            "file.open" -> {
                val place = project(args[0])
                val file = withContext(Dispatchers.IO) { deskFile(place.root, args[1]) }
                check(file.isFile) { "No such file." }
                model.openFileInEditor(args[1], manager.open(WindowType.Editor, place.id))
                return ok("Opened ${args[1]}")
            }
            "sessions" -> return ok("Conversations").put("sessions", JSONArray(sessionsOf(shell, model.state.value.projects)
                .sortedByDescending { it.updated }.take(60).map { item ->
                    JSONObject().put("session", short(item.window.id)).put("title", item.title).put("agent", agentShort(item.window.ui["provider"]))
                        .put("project", item.project).put("state", stateOf(item.window)).put("pinned", item.window.pinned)
                }))
            "session.start" -> {
                val agent = liveAgents[args[0].lowercase()] ?: error("Choose codex, claude, grok or antigravity.")
                val place = project(args[1])
                if (model.worksInOwnScreen(agent)) {
                    val own = manager.open(WindowType.Agent, place.id, agent.label, background = true,
                        initialUi = mapOf("provider" to agent.name, "view" to "terminal", "min" to "1", "chatPreview" to args[2].take(120)))
                    model.startInOwnScreen(own, agent, args[2])
                    return ok("${agent.label} is starting in its own screen in ${place.name}. Follow it with jobs and job.log.").put("session", short(own.id))
                }
                val target = manager.open(WindowType.Agent, place.id, agent.label, background = true,
                    initialUi = mapOf("provider" to agent.name, "view" to "chat", "min" to "1", "chatPreview" to args[2].take(120)))
                model.startChat(target, agent)
                check(deliver(target.id, args[2])) { "${agent.label} did not take the message. Session ${short(target.id)} may need a sign-in or setup. Do not send it twice." }
                return ok("${agent.label} is working in ${place.name}").put("session", short(target.id))
            }
            "session.send" -> {
                val target = session(args[0])
                val agent = Agent.entries.firstOrNull { it.name == target.ui["provider"] } ?: error("This conversation cannot be continued from here.")
                if (model.chat(target.id)?.state?.value?.ended != false) model.startChat(target, agent)
                check(deliver(target.id, args[1])) { "The message was not taken. Read the session before trying again." }
                return ok("Sent").put("session", short(target.id))
            }
            "session.read" -> return read(session(args[0]))
            "session.wait" -> {
                val target = session(args[0])
                val seconds = (args.getOrNull(1)?.toIntOrNull() ?: 120).coerceIn(1, 280)
                withTimeoutOrNull(seconds * 1000L) { store.state.first { stateOf(target) != "working" || !allowed() } }
                check(allowed()) { "Control is off." }
                return read(target)
            }
            "session.stop" -> { model.stopChat(session(args[0]).id); return ok("Asked it to stop") }
            "session.rename" -> {
                val target = session(args[0])
                manager.rename(target.id, args[1].take(80))
                manager.saveUi(target.id, mapOf(SESSION_NAMED to "1"))
                return ok("Renamed")
            }
            "session.pin" -> { manager.pin(session(args[0]).id); return ok("Done") }
            "session.archive" -> {
                val target = session(args[0])
                manager.saveUi(target.id, mapOf(SESSION_ARCHIVED to "1"))
                manager.close(target.id)
                return ok("Archived")
            }
            "jobs" -> return ok("Work").put("jobs", JSONArray(shell.jobs.sortedByDescending { it.updatedAt }.take(40).map(::describe)))
            "job.log" -> {
                val target = job(args[0])
                return describe(target).put("ok", true).put("output", ownerExcerpt(withContext(Dispatchers.IO) { model.jobLog(target) }))
            }
            "job.stop" -> {
                val target = job(args[0])
                check(target.active) { "It is not running." }
                confirm("Stop ${target.title}?", projectName(target.projectId) ?: "Its unfinished work ends.", "Stop", allowed)
                check(store.jobs.stop(target.id)) { "It could not be stopped." }
                return ok("Stopping")
            }
            "run" -> {
                val place = project(args[0])
                val id = model.runDeskCommand(place, args[1], background = true) ?: error("The command could not start.")
                return ok("Running in ${place.name}").put("job", short(id))
            }
            "settings" -> {
                val prefs = checkNotNull(model.desktopPrefs) { "Open Orion on the phone first." }
                return ok("Settings").put("settings", JSONArray(listOf(
                    setting("layout", prefs.layoutMode.name.lowercase(), "auto, phone, desk"), setting("scale", prefs.deskScale.toString(), "0.85 to 1.75"),
                    setting("dock", if (prefs.dockPinned) "on" else "off", "on, off"), setting("widgets", if (prefs.showWidgets) "on" else "off", "on, off"),
                    setting("awake", if (shell.keepCpuAwake) "on" else "off", "on, off"),
                    setting("sessions_awake", if (shell.keepSessionsAwake) "on" else "off", "on, off"),
                    setting("speak_up", if (OwnerAccess.aware(host)) "on" else "off", "on, off"),
                    setting("ask_with", agentShort(prefs.assistantProvider).orEmpty(), "claude, codex, grok, antigravity"))))
            }
            "set" -> {
                val prefs = checkNotNull(model.desktopPrefs) { "Open Orion on the phone first." }
                val value = args[1].lowercase()
                fun on() = when (value) { "on" -> true; "off" -> false; else -> error("Use on or off.") }
                when (args[0].lowercase()) {
                    "layout" -> prefs.updateLayoutMode(DeskLayoutMode.entries.firstOrNull { it.name.lowercase() == value } ?: error("Use auto, phone or desk."))
                    "scale" -> prefs.updateDeskScale(value.toFloatOrNull()?.takeIf { it in .85f..1.75f } ?: error("Use 0.85 to 1.75."))
                    "dock" -> prefs.updateDockPinned(on())
                    "widgets" -> prefs.updateShowWidgets(on())
                    "awake" -> store.setKeepCpuAwake(on())
                    "sessions_awake" -> store.setKeepSessionsAwake(on())
                    "speak_up" -> OwnerAccess.setAware(host, on())
                    "ask_with" -> check(prefs.updateAssistantProvider((liveAgents[value] ?: error("Use claude, codex, grok or antigravity.")).name)) { "It could not be changed." }
                    else -> error("Unknown setting. Run settings.")
                }
                return ok("${args[0]} is now $value")
            }
            "linux" -> {
                val apps = model.linuxApps.value
                val wanted = args.firstOrNull() ?: return ok("Linux apps").put("apps", JSONArray(apps.map { it.name }.distinct().take(80)))
                model.openLinuxApp(apps.filter { it.name.equals(wanted, true) }.singleOrNull() ?: error("No single Linux app has that name. Run linux."))
                return ok("Opening $wanted")
            }
            "phone.apps", "phone.open" -> {
                val apps = withContext(Dispatchers.IO) {
                    host.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .map { it.loadLabel(host.packageManager).toString() to it.activityInfo.packageName }.distinct().sortedBy { it.first.lowercase() }
                }
                if (name == "phone.apps") return ok("Android apps").put("apps", JSONArray(apps.map { it.first }
                    .filter { args.isEmpty() || it.contains(args[0], true) }.distinct().take(120)))
                val target = apps.filter { it.first.equals(args[0], true) }.singleOrNull() ?: error("No single app has that name. Run phone.apps.")
                check(allowed()) { "Control is off." }
                if (OrionDeviceService.active != null) return model.phone.open(target.second, request ?: ownerMessages(), allowed)
                val intent = host.packageManager.getLaunchIntentForPackage(target.second) ?: error("Android cannot open it.")
                host.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return ok("Asked Android to open ${target.first}")
            }
            "phone.settings" -> {
                host.startActivity(devicePanel(host.packageName, args[0]) ?: error("Use wifi, bluetooth, battery or orion_settings."))
                return ok("Opened the phone's settings")
            }
            else -> error("Unknown command.")
        }
    }

    private fun refreshFiles(projectId: String) = store.state.value.windows
        .filter { it.open && it.projectId == projectId && it.type == WindowType.Files }.forEach { model.refreshFiles(it) }

    private fun setting(name: String, value: String, allowed: String) = JSONObject().put("setting", name).put("value", value).put("allowed", allowed)

    private fun describe(job: ShellJob) = JSONObject().put("job", short(job.id)).put("title", job.title).put("kind", job.kind.name)
        .put("project", projectName(job.projectId)).put("window", short(job.windowId)).put("needsOwner", job.input != null)
        .put("state", if (job.isOpenEndedSession && job.active) "open" else job.state.name)

    private fun stateOf(window: ShellWindow): String {
        val frame = model.chat(window.id)?.state?.value
        val jobs = store.state.value.jobs.filter { it.windowId == window.id }
        return when {
            jobs.any { it.input != null } || frame?.items?.any { it is PermissionItem && it.chosen == null } == true -> "needs the owner"
            frame?.working == true || jobs.any { it.active && it.kind == JobKind.Agent && !it.isOpenEndedSession } -> "working"
            jobs.firstOrNull()?.state == OrionJobState.Failed -> "failed"
            else -> "idle"
        }
    }

    private suspend fun read(window: ShellWindow): JSONObject {
        val items = model.chat(window.id)?.state?.value?.items ?: model.savedChat(window.id)
        val messages = items.mapNotNull { item ->
            when (item) {
                is UserMessage -> "user" to item.text
                is AgentText -> if (item.thought || item.text.isBlank()) null else "agent" to item.text
                else -> null
            }
        }.takeLast(6)
        return ok(window.sessionTitle).put("session", short(window.id)).put("state", stateOf(window))
            .put("messages", JSONArray(messages.map { (who, text) -> JSONObject().put("from", who).put("text", ownerExcerpt(text)) }))
    }

    /** Sends once, after the agent is connected and free. */
    private suspend fun deliver(id: String, text: String): Boolean = withTimeoutOrNull(45_000) {
        val client = snapshotFlow { model.chat(id) }.first { it != null && !it.state.value.ended }!!
        val frame = client.state.first { it.connected && !it.configuring || it.ended }
        !frame.ended && model.chat(id) === client && client.acceptDraft(text)
    } == true

    private fun screenText(root: android.view.View): String {
        val lines = mutableListOf<String>()
        var budget = 1500
        fun scan(node: SemanticsNode) {
            if (--budget < 0) return
            val c = node.config
            if (c.contains(SemanticsProperties.Password) || c.contains(SemanticsProperties.InvisibleToUser)) return
            if (!node.boundsInWindow.isEmpty) {
                val text = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: c.getOrNull(SemanticsProperties.EditableText)?.text
                if (!text.isNullOrBlank() && lines.lastOrNull() != text) lines += text.take(400)
            }
            node.children.forEach(::scan)
        }
        fun visit(view: android.view.View) {
            if (!view.isShown || view.alpha == 0f) return
            if (view is RootForTest) scan(view.semanticsOwner.rootSemanticsNode)
            else if (view is android.view.ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        visit(root)
        return lines.joinToString("\n")
    }
}
