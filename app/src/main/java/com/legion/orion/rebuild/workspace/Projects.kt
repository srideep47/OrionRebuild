package com.legion.orion.rebuild.workspace

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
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

    suspend fun create(name: String, starter: Starter, initialize: suspend (Project) -> Unit): Project =
        createWithCommands(name, starter) { project ->
            initialize(project)
            if (starter == Starter.Native) ProjectCommands("make", "./hello") else null
        }

    internal suspend fun restore(name: String, uri: Uri, password: CharArray): Project =
        createWithCommands(name, Starter.Empty) { target ->
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                ProjectBackup.restore(target.root, password, input)
            }
        }

    private suspend fun createWithCommands(
        name: String, starter: Starter, initialize: suspend (Project) -> ProjectCommands?,
    ): Project {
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
            val commands = initialize(project)
            val records = JSONArray()
            for (item in list() + project) {
                records.put(JSONObject().put("id", item.id).put("name", item.name))
            }
            val edit = preferences.edit().putString("projects", records.toString())
            if (commands != null) {
                edit.putString("build:" + project.id, commands.build)
                    .putString("run:" + project.id, commands.run)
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

    fun copyEntry(project: Project, relative: String, targetDir: String) {
        val source = entry(project, relative)
        val destParent = resolve(project, targetDir)
        check(destParent.isDirectory) { "Destination is not a folder." }
        if (source.isDirectory) {
            check(!destParent.canonicalFile.toPath().startsWith(source.canonicalFile.toPath())) {
                "Cannot copy a folder inside itself."
            }
        }
        val dest = uniqueDest(destParent, source.name)
        Files.walk(source.toPath()).use { paths ->
            paths.forEach { src ->
                val rel = source.toPath().relativize(src).toString()
                if (rel.split('/', '\\').contains(".git")) return@forEach
                val out = dest.toPath().resolve(rel)
                if (Files.isDirectory(src)) Files.createDirectories(out)
                else {
                    Files.createDirectories(out.parent)
                    Files.copy(src, out)
                }
            }
        }
    }

    fun moveEntry(project: Project, relative: String, targetDir: String) {
        val source = entry(project, relative)
        val destParent = resolve(project, targetDir)
        check(destParent.isDirectory) { "Destination is not a folder." }
        if (source.isDirectory) {
            check(!destParent.canonicalFile.toPath().startsWith(source.canonicalFile.toPath())) {
                "Cannot move a folder inside itself."
            }
        }
        val dest = uniqueDest(destParent, source.name)
        Files.move(source.toPath(), dest.toPath())
    }

    fun moveToTrash(project: Project, relative: String): String {
        val source = entry(project, relative)
        val trashDir = File(project.root, TRASH_DIR).apply { mkdirs() }
        val stamped = "${System.currentTimeMillis()}_${source.name}"
        val dest = uniqueDest(trashDir, stamped)
        Files.move(source.toPath(), dest.toPath())
        return stamped
    }

    fun listTrash(project: Project): List<String> {
        val trashDir = File(project.root, TRASH_DIR)
        if (!trashDir.isDirectory) return emptyList()
        return trashDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.map { it.name }
    }

    fun restoreFromTrash(project: Project, trashName: String, targetDir: String) {
        val trashDir = File(project.root, TRASH_DIR).canonicalFile
        val source = File(trashDir, entryName(trashName)).canonicalFile
        require(source.toPath().startsWith(trashDir.toPath()) && source.exists()) { "Trash item missing." }
        val origName = trashName.substringAfter('_', trashName)
        val destParent = resolve(project, targetDir)
        val dest = uniqueDest(destParent, origName)
        Files.move(source.toPath(), dest.toPath())
    }

    fun compressEntry(project: Project, relative: String): String {
        val source = entry(project, relative)
        val parent = requireNotNull(source.parentFile) { "Invalid path parent." }
        val zipFile = uniqueDest(parent, "${source.name}.zip")
        val base = parent.toPath()
        ZipOutputStream(zipFile.outputStream().buffered()).use { archive ->
            Files.walk(source.toPath()).use { paths ->
                paths.filter {
                    Files.isRegularFile(it, NOFOLLOW_LINKS) && base.relativize(it).none { part -> part.toString() == ".git" }
                }.forEach { file ->
                    archive.putNextEntry(ZipEntry(base.relativize(file).toString().replace('\\', '/')))
                    Files.newInputStream(file).use { input -> input.copyTo(archive, 64 * 1024) }
                    archive.closeEntry()
                }
            }
        }
        return zipFile.name
    }

    fun extractArchive(project: Project, relative: String): String {
        val archiveFile = entry(project, relative)
        check(archiveFile.isFile) { "Archive not found." }
        val parent = requireNotNull(archiveFile.parentFile) { "Invalid path parent." }
        val targetName = archiveFile.nameWithoutExtension.ifBlank { "extracted" }
        val destDir = uniqueDest(parent, targetName).apply { mkdirs() }
        val destRoot = destDir.canonicalFile.toPath()
        ZipInputStream(archiveFile.inputStream().buffered()).use { zip ->
            while (true) {
                val item = zip.nextEntry ?: break
                val target = destRoot.resolve(item.name).normalize()
                require(target.startsWith(destRoot) && '\\' !in item.name) { "Archive contains invalid path." }
                if (target == destRoot || destRoot.relativize(target).any { it.toString() == ".git" }) continue
                if (item.isDirectory) Files.createDirectories(target)
                else {
                    Files.createDirectories(target.parent)
                    target.toFile().outputStream().use { out -> zip.copyTo(out, 64 * 1024) }
                }
            }
        }
        return destDir.name
    }

    fun exportFile(project: Project, relative: String, uri: Uri) {
        val file = resolve(project, relative)
        check(file.isFile) { "Only files can be exported individually; compress folders to .zip first." }
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open export destination.")
        output.use { out -> file.inputStream().use { input -> input.copyTo(out, 64 * 1024) } }
    }

    fun isLikelyText(project: Project, relative: String): Boolean {
        val file = resolve(project, relative)
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() > 1024 * 1024) return false
        val probeSize = minOf(file.length(), 4096L).toInt()
        val buf = ByteArray(probeSize)
        file.inputStream().use { it.read(buf) }
        return 0.toByte() !in buf
    }

    private fun uniqueDest(parent: File, desiredName: String): File {
        var candidate = File(parent, desiredName)
        if (!Files.exists(candidate.toPath(), NOFOLLOW_LINKS)) return candidate
        val stem = desiredName.substringBeforeLast('.', desiredName)
        val ext = if ('.' in desiredName && !desiredName.startsWith('.')) "." + desiredName.substringAfterLast('.') else ""
        var idx = 2
        while (true) {
            candidate = File(parent, "$stem ($idx)$ext")
            if (!Files.exists(candidate.toPath(), NOFOLLOW_LINKS)) return candidate
            idx++
        }
    }

    companion object {
        const val TRASH_DIR = ".orion-trash"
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

    suspend fun importFolder(project: Project, directory: String, tree: Uri): String {
        val operation = currentCoroutineContext()
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val source = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val name = entryName(displayName(source))
        val parent = resolve(project, directory)
        val destination = File(parent, name)
        check(!Files.exists(destination.toPath(), NOFOLLOW_LINKS)) { "$name already exists." }
        val staging = Files.createTempDirectory(parent.toPath(), ".orion-folder-").toFile()
        val ancestors = mutableSetOf<String>()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val buffer = ByteArray(64 * 1024)
        fun copyChildren(id: String, folder: File, depth: Int) {
            operation.ensureActive()
            check(depth < 128 && ancestors.add(id)) { "The selected folder contains a repeated or deeply nested directory." }
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            val entries = resolver.query(children, columns, null, null, null)?.use { items ->
                buildList<Triple<String, String, String>> {
                    while (items.moveToNext()) add(Triple(items.getString(0), items.getString(1), items.getString(2)))
                }
            } ?: error("Could not open a folder in $name.")
            for ((childId, label, mime) in entries) {
                operation.ensureActive()
                if (label.trim() == ".git") continue
                val output = File(folder, entryName(label))
                if (mime == Document.MIME_TYPE_DIR) {
                    check(output.mkdir()) { "Duplicate directory: $label" }
                    copyChildren(childId, output, depth + 1)
                } else {
                    check(output.createNewFile()) { "Duplicate file: $label" }
                    val document = DocumentsContract.buildDocumentUriUsingTree(tree, childId)
                    resolver.openInputStream(document)?.use { input ->
                        output.outputStream().use { out ->
                            while (true) {
                                operation.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                out.write(buffer, 0, count)
                            }
                        }
                    } ?: error("Could not read $label.")
                }
            }
            ancestors.remove(id)
        }
        try {
            copyChildren(rootId, staging, 0)
            operation.ensureActive()
            Files.move(staging.toPath(), destination.toPath())
        } finally {
            staging.deleteRecursively()
        }
        return name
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

    suspend fun exportArchive(project: Project, uri: Uri): Int {
        require(project.id != DRIVE_ID) { "Choose a project folder before sharing source." }
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the destination.")
        return SourceArchive.write(project.root.toPath(), output)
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
