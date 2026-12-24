package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.ShellResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The host owns file boundaries even when the guest cannot start its kernel sandbox. */
internal class OrionWorkspaceTools(project: File, val automatic: (List<String>) -> Boolean = { false },
                                   /** Orion's own controls, only for its assistant. Runs one command line and returns its answer. */
                                   val control: (suspend (String) -> JSONObject)? = null,
                                   private val command: suspend (List<String>) -> ShellResult) {
    private val root = project.canonicalFile

    fun fileOperation(name: String, params: JSONObject, writable: Boolean): String {
        val path = params.opt("path") as? String ?: error("A project-relative path is required.")
        val file = resolve(path)
        return when (name) {
            LIST -> {
                require(file.isDirectory) { "Choose a project directory." }
                val names = file.listFiles()?.asSequence()?.filterNot { protected(it.name) }?.sortedBy { it.name }?.take(150)
                    ?.map { it.name + if (it.isDirectory) "/" else "" }?.toList() ?: error("The directory could not be read.")
                names.joinToString("\n").ifEmpty { "The directory is empty." }
            }
            READ -> {
                require(file.isFile) { "The project file does not exist." }
                val bytes = file.inputStream().use { stream ->
                    val buffer = ByteArray(MAX_FILE_BYTES + 1)
                    var size = 0
                    while (size < buffer.size) {
                        val count = stream.read(buffer, size, buffer.size - size)
                        if (count < 0) break
                        size += count
                    }
                    buffer.copyOf(size)
                }
                require(bytes.size <= MAX_FILE_BYTES && bytes.none { it == 0.toByte() }) { "Choose a text file up to 128 KiB." }
                bytes.decodeToString(throwOnInvalidSequence = true)
            }
            WRITE -> {
                check(writable) { "This Codex session is read-only." }
                require(file != root && !file.isDirectory) { "Choose a project file." }
                val bytes = (params.opt("content") as? String ?: error("Text content is required.")).toByteArray()
                require(bytes.size <= MAX_FILE_BYTES) { "The text exceeds 128 KiB." }
                val parent = requireNotNull(file.parentFile)
                check(parent.isDirectory || parent.mkdirs()) { "Could not create the project directory." }
                val temporary = Files.createTempFile(parent.toPath(), ".orion-", ".tmp")
                try {
                    Files.write(temporary, bytes)
                    if (file.canExecute()) temporary.toFile().setExecutable(true, true)
                    Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(temporary)
                }
                "Wrote $path (${bytes.size} bytes)."
            }
            else -> error("Unknown Orion tool.")
        }
    }

    fun arguments(params: JSONObject): List<String> {
        val array = params.optJSONArray("argv") ?: error("Pass the executable and arguments in argv.")
        require(array.length() in 1..48) { "argv must contain 1 to 48 arguments." }
        val values = List(array.length()) { index -> array.get(index) as? String ?: error("Every argument must be text.") }
        require(values.first().isNotBlank() && !values.first().startsWith('-') && '=' !in values.first() &&
            values.sumOf(String::length) <= 4096 && values.none { '\u0000' in it }) { "Invalid command arguments." }
        return values
    }

    /** Several steps in one call. Stops at the first that fails, so nothing builds on a mistake. */
    suspend fun control(params: JSONObject): Pair<Boolean, String> {
        val run = control ?: error("Only Orion's own assistant has this tool.")
        val lines = params.optJSONArray("commands") ?: error("Pass commands as a list of lines.")
        require(lines.length() in 1..12) { "Pass 1 to 12 commands." }
        val answers = JSONArray()
        for (index in 0 until lines.length()) {
            val line = lines.optString(index).trim().removePrefix("orionctl app ")
            val answer = try { run(line) } catch (error: IllegalStateException) { JSONObject().put("ok", false).put("error", error.message) }
                catch (error: IllegalArgumentException) { JSONObject().put("ok", false).put("error", error.message) }
            answers.put(JSONObject().put("command", line).put("answer", answer))
            if (!answer.optBoolean("ok", true)) {
                if (index < lines.length() - 1) answers.put(JSONObject().put("notRun", lines.length() - 1 - index))
                return false to answers.toString()
            }
        }
        return true to answers.toString()
    }

    suspend fun execute(argv: List<String>): ShellResult = command(argv)

    private fun resolve(path: String): File {
        val segments = path.split('/')
        require(path.length <= 1024 && !path.startsWith('/') && '\u0000' !in path && segments.none { it == ".." || protected(it) }) {
            "Use a path inside the selected project. Agent and Git metadata are excluded."
        }
        val file = File(root, path).canonicalFile
        val base = root.toPath()
        require(file.toPath().startsWith(base) && base.relativize(file.toPath()).none { protected(it.toString()) }) {
            "This path leaves the project or points to protected metadata."
        }
        return file
    }

    private fun protected(name: String) = name in setOf(".git", ".codex", ".ssh", ".gnupg")

    companion object {
        const val LIST = "orion_list_files"
        const val READ = "orion_read_file"
        const val WRITE = "orion_write_file"
        const val EXECUTE = "orion_run_command"
        const val CONTROL = "orion"
        private const val MAX_FILE_BYTES = 128 * 1024

        /** What a step did, in the words of the command itself instead of the tool's name. */
        fun stepTitle(tool: String, args: JSONObject?): String? = when (tool) {
            EXECUTE -> args?.optJSONArray("argv")?.let { argv ->
                val words = List(argv.length()) { argv.optString(it) }
                if (words.take(2) == listOf("orionctl", "app")) words.drop(2).joinToString(" ").asStep() else words.joinToString(" ")
            }
            CONTROL -> args?.optJSONArray("commands")?.let { lines -> List(lines.length()) { lines.optString(it).asStep() }.joinToString(", then ") }
            READ -> args?.optString("path")
            WRITE -> args?.optString("path")
            LIST -> args?.optString("path")?.let { if (it == "." || it.isBlank()) "project folder" else it }
            else -> null
        }?.takeIf { it.isNotBlank() }
        /** A command the way it would be typed, so an approval can be read at a glance. Odd arguments are quoted. */
        fun readable(argv: List<String>) = argv.joinToString(" ") { word ->
            if (word.isNotEmpty() && word.all { it.isLetterOrDigit() || it in "_-./:=,@%+~" }) word else "'" + word.replace("'", "'\\''") + "'"
        }
        private fun String.asStep() = trim().replaceFirst('.', ' ').replaceFirstChar { it.uppercase() }

        fun controlSpecification(commands: List<String>): JSONObject = spec(CONTROL, "Control all of Orion and the phone. Takes command lines and runs them in order, " +
            "stopping at the first that fails. Send everything a request needs in one call when you already know the steps. Quote names with spaces. Commands:\n" +
            commands.joinToString("\n"), "commands" to JSONObject().put("type", "array").put("items", text()).put("minItems", 1).put("maxItems", 12))

        fun specifications() = JSONArray()
            .put(spec(LIST, "List entries in a project-relative directory. Use . for the project root.", "path" to text()))
            .put(spec(READ, "Read a UTF-8 text file relative to the selected project.", "path" to text()))
            .put(spec(WRITE, "Create or replace a UTF-8 text file relative to the selected project.", "path" to text(), "content" to text()))
            .put(spec(EXECUTE, "Run an Ubuntu command in the project after the user approves this exact command. Pass argv without shell quoting.",
                "argv" to JSONObject().put("type", "array").put("items", text()).put("minItems", 1)))

        private fun text() = JSONObject().put("type", "string")
        private fun spec(name: String, description: String, vararg fields: Pair<String, JSONObject>): JSONObject {
            val properties = JSONObject().also { result -> fields.forEach { (key, value) -> result.put(key, value) } }
            val input = JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(fields.map { it.first })).put("additionalProperties", false)
            return JSONObject().put("type", "function").put("name", name).put("description", description).put("inputSchema", input)
        }
    }
}
