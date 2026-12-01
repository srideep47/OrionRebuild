package com.legion.orion.rebuild.workspace

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

data class Project(val id: String, val name: String, val root: File)

/** The Orion drive: Ubuntu's home folder, shown in Files as the root of everything. */
const val DRIVE_ID = "drive"
/** A folder on the Orion drive opened as a workspace; the id carries its path relative to the drive. */
const val FOLDER_PREFIX = "dir:"
data class ProjectCommands(val build: String = "", val run: String = "")

enum class Starter(val label: String) { Empty("Empty project"), Android("Android app"), Native("C project") }

class Projects(private val context: Context) {
    private val storage = File(context.filesDir, "projects").apply { mkdirs() }
    private val preferences = context.getSharedPreferences("workspace", Context.MODE_PRIVATE)

    var selected: String?
        get() = preferences.getString("selected", null)
        set(value) { preferences.edit().putString("selected", value).apply() }

    fun commands(project: Project) = ProjectCommands(
        build = preferences.getString("build:${project.id}", "").orEmpty(),
        run = preferences.getString("run:${project.id}", "").orEmpty(),
    )

    fun saveCommands(project: Project, commands: ProjectCommands) {
        preferences.edit()
            .putString("build:${project.id}", commands.build)
            .putString("run:${project.id}", commands.run)
            .apply()
    }

    fun list(): List<Project> {
        val records = JSONArray(preferences.getString("projects", "[]"))
        return (0 until records.length()).map { index ->
            val record = records.getJSONObject(index)
            val id = record.getString("id")
            Project(id, record.getString("name"), File(storage, id))
        }.filter { it.root.isDirectory }
    }

    suspend fun create(name: String, starter: Starter, initialize: suspend (Project) -> Unit): Project {
        val label = name.trim().ifBlank { error("Enter a project name.") }
        require(label.length <= 80) { "Use a project name of at most 80 characters." }
        val project = UUID.randomUUID().toString().let { Project(it, label, File(storage, it)) }
        check(project.root.mkdir()) { "Could not create the project directory." }
        try {
            when (starter) {
                Starter.Android -> {
                    copyAssets("starters/android", project.root)
                    val manifest = File(project.root, "app/src/main/AndroidManifest.xml")
                    val packageSuffix = project.id.replace("-", "")
                    manifest.writeText(manifest.readText().replace(
                        "package=\"com.legion.orion.rebuild.sample\"",
                        "package=\"com.legion.orion.sample.p$packageSuffix\"",
                    ))
                }
                Starter.Native -> copyAssets("starters/native", project.root)
                Starter.Empty -> Unit
            }
            initialize(project)
            val records = JSONArray()
            for (item in list() + project) {
                records.put(JSONObject().put("id", item.id).put("name", item.name))
            }
            val edit = preferences.edit().putString("projects", records.toString())
            if (starter == Starter.Native) {
                edit.putString("build:${project.id}", "make")
                    .putString("run:${project.id}", "./hello")
            }
            check(edit.commit()) {
                "Could not save the new project."
            }
            return project
        } catch (error: Exception) {
            Files.walk(project.root.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
            throw error
        }
    }

    fun resolve(project: Project, relative: String): File {
        val root = project.root.canonicalFile
        val file = File(root, relative).canonicalFile
        require(file.toPath().startsWith(root.toPath())) { "This path is outside the project." }
        require(!relative.split('/').contains(".git") &&
            !root.toPath().relativize(file.toPath()).any { it.toString() == ".git" }) {
            "Use Git to access repository metadata."
        }
        return file
    }

    fun createEntry(project: Project, directory: String, name: String, folder: Boolean) {
        val label = entryName(name)
        val parent = resolve(project, directory)
        val file = File(parent, label)
        check(if (folder) file.mkdir() else file.createNewFile()) { "Could not create $label. The name may already exist." }
    }

    fun renameEntry(project: Project, relative: String, newName: String) {
        val source = entry(project, relative)
        val target = File(source.parentFile, entryName(newName))
        if (source != target) Files.move(source.toPath(), target.toPath())
    }

    fun deleteEntry(project: Project, relative: String) {
        val target = entry(project, relative).toPath()
        Files.walk(target).use { files ->
            files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }

    private fun entry(project: Project, relative: String): File {
        val base = resolve(project, relative.substringBeforeLast('/', ""))
        return File(base, entryName(relative.substringAfterLast('/')))
    }

    fun importFile(project: Project, directory: String, uri: Uri): String {
        val label = entryName(displayName(uri))
        val path = resolve(project, directory)
        val target = File(path, label)
        check(!Files.exists(target.toPath(), NOFOLLOW_LINKS)) { "$label already exists." }
        val temporary = File.createTempFile(".orion-import-", ".tmp", path)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { input.copyTo(it) }
            } ?: error("Could not open $label.")
            check(!Files.exists(target.toPath(), NOFOLLOW_LINKS)) { "$label already exists." }
            Files.move(temporary.toPath(), target.toPath())
        } finally {
            temporary.delete()
        }
        return label
    }

    suspend fun importArchive(uri: Uri, initialize: suspend (Project) -> Unit): Project {
        val context = currentCoroutineContext()
        val label = displayName(uri).substringBeforeLast('.').ifBlank { "Imported project" }
        return create(label.take(80), Starter.Empty) { project ->
            val root = project.root.toPath()
            val input = this.context.contentResolver.openInputStream(uri) ?: error("Could not open the archive.")
            ZipInputStream(input.buffered()).use { archive ->
                while (true) {
                    context.ensureActive()
                    val entry = archive.nextEntry ?: break
                    val target = root.resolve(entry.name).normalize()
                    require(target.startsWith(root) && '\\' !in entry.name) { "The archive contains an invalid path." }
                    if (target == root || root.relativize(target).any { it.toString() == ".git" }) continue
                    if (entry.isDirectory) Files.createDirectories(target)
                    else {
                        Files.createDirectories(target.parent)
                        check(Files.notExists(target)) { "Duplicate file in the archive: ${entry.name}" }
                        target.toFile().outputStream().use { copyArchiveData(archive, it, context) }
                    }
                }
            }
            check(project.root.list().orEmpty().isNotEmpty()) { "The project archive is empty." }
            initialize(project)
        }
    }

    suspend fun exportArchive(project: Project, uri: Uri) {
        val execution = currentCoroutineContext()
        val root = project.root.toPath()
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the destination.")
        ZipOutputStream(output.buffered()).use { archive ->
            Files.walk(root).use { entries ->
                entries.filter {
                    Files.isRegularFile(it, NOFOLLOW_LINKS) && root.relativize(it).none { part -> part.toString() == ".git" }
                }.forEach { file ->
                    archive.putNextEntry(ZipEntry(root.relativize(file).toString()))
                    Files.newInputStream(file).use { copyArchiveData(it, archive, execution) }
                    archive.closeEntry()
                }
            }
        }
    }

    private fun copyArchiveData(input: InputStream, output: OutputStream, execution: CoroutineContext) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            execution.ensureActive()
            val count = input.read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
        }
    }

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: error("The selected file has no name.")

    private fun entryName(name: String): String {
        val label = name.trim()
        require(label.isNotEmpty() && label !in listOf(".", "..", ".git") && '/' !in label &&
            '\\' !in label && label.none(Char::isISOControl)) { "Enter a valid file or folder name." }
        return label
    }

    fun read(project: Project, relative: String): String {
        val file = resolve(project, relative)
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() <= 1024 * 1024) {
            "The editor supports text files up to 1 MiB."
        }
        val bytes = file.readBytes()
        require(0.toByte() !in bytes) { "This file contains binary data." }
        return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }

    fun save(project: Project, relative: String, savedText: String, text: String) {
        val file = resolve(project, relative)
        check(file.isFile && read(project, relative) == savedText) {
            "The file changed on disk. Copy your edits before reopening it."
        }
        val temp = File.createTempFile(".orion-", ".tmp", file.parentFile)
        try {
            temp.writeText(text)
            if (file.canExecute()) temp.setExecutable(true, false)
            Os.rename(temp.path, file.path)
        } finally {
            temp.delete()
        }
    }

    private fun copyAssets(path: String, destination: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isNotEmpty()) {
            destination.mkdirs()
            for (child in children) copyAssets("$path/$child", File(destination, child))
        } else {
            context.assets.open(path).use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }
}
