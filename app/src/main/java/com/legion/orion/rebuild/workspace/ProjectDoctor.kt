package com.legion.orion.rebuild.workspace

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.ArrayDeque
import org.json.JSONArray
import org.json.JSONObject

/** A bounded inventory. Never evaluates a manifest, executes project code or opens an environment file. */
internal object ProjectDoctor {
    private val ignore = setOf("node_modules", "target", "dist", "build", "vendor", "out", "__pycache__", "venv")
    private const val LIMIT = 4096
    private const val FOLDERS = 128
    private const val RESULTS = 48
    private const val DEPTH = 3

    data class Component(val folder: String, val stack: String, val requires: List<String>, val hint: String)
    data class Inventory(val modules: List<Component>, val limited: Boolean, val folders: Int)
    data class Report(
        val inventory: Inventory, val available: Set<String>, val workers: Int, val androidReady: Boolean,
        val profile: String = "Automatic", val gradleHeapMib: Int = 0,
    ) {
        fun missing(component: Component) = component.requires.filterNot { requirement ->
            requirement.split(" / ").any(available::contains)
        }

        fun json() = JSONObject()
            .put("scope", "Project markers, up to 3 levels. No dependency or credential checks.")
            .put("folders", inventory.folders).put("limited", inventory.limited)
            .put("hardwareProfile", profile).put("gradleHeapMiB", gradleHeapMib)
            .put("recommendedWorkers", workers).put("orionAndroidKitReady", androidReady)
            .put("toolsOnPath", JSONArray(available.sorted()))
            .put("components", JSONArray().apply {
                inventory.modules.forEach { module ->
                    put(JSONObject().put("folder", module.folder).put("type", module.stack)
                        .put("missingTools", JSONArray(missing(module))).put("next", module.hint))
                }
            })
    }

    fun scan(root: File, nested: Boolean = true): Inventory {
        val base = root.toPath().toAbsolutePath().normalize()
        require(Files.isDirectory(base, NOFOLLOW_LINKS)) { "Open a real project folder." }
        val dirs = ArrayDeque<Pair<Path, Int>>()
        dirs.add(base to 0)
        val modules = mutableListOf<Component>()
        var entries = 0
        var folders = 0
        var limited = false
        while (dirs.isNotEmpty() && entries < LIMIT && folders < FOLDERS && modules.size < RESULTS) {
            val (path, depth) = dirs.removeFirst()
            val names = mutableSetOf<String>()
            var appFolder = false
            val children = mutableListOf<Path>()
            try {
                Files.newDirectoryStream(path).use { stream ->
                    folders++
                    for (entry in stream) {
                        if (entries >= LIMIT) { limited = true; break }
                        entries++
                        val name = entry.fileName.toString()
                        if (name.startsWith('.') || name in ignore) continue
                        if (Files.isRegularFile(entry, NOFOLLOW_LINKS)) names.add(name)
                        else if ((name == "app" || (nested && depth < DEPTH)) && Files.isDirectory(entry, NOFOLLOW_LINKS)) {
                            if (name == "app") appFolder = true
                            if (!nested || depth >= DEPTH) continue
                            if (folders + dirs.size + children.size < FOLDERS) children.add(entry)
                            else limited = true
                        }
                    }
                }
            } catch (error: java.io.IOException) {
                if (path == base) throw error
                limited = true
                continue
            }
            val label = base.relativize(path).joinToString("/").ifEmpty { "." }
            fun add(stack: String, hint: String, vararg tools: String) {
                if (modules.size >= RESULTS) limited = true
                else modules.add(Component(label, stack, tools.toList(), hint))
            }
            if ("package.json" in names) {
                val locks = listOf("pnpm-lock.yaml" to "pnpm", "yarn.lock" to "yarn",
                    "package-lock.json" to "npm", "npm-shrinkwrap.json" to "npm", "bun.lock" to "bun",
                    "bun.lockb" to "bun").filter { it.first in names }.map { it.second }.distinct()
                val manager = locks.singleOrNull()
                val hint = when {
                    locks.size > 1 -> "Multiple lockfile formats. Check the repository's package manager before installing."
                    manager == null -> "Check packageManager and scripts in package.json before installing."
                    else -> "Use the $manager lockfile. Review scripts before installing dependencies."
                }
                val tools = if (manager == "bun") listOf("bun") else listOfNotNull("node", manager)
                add("JavaScript / TypeScript", hint, *tools.toTypedArray())
            }
            if (names.any { it in setOf("requirements.txt", "pyproject.toml", "Pipfile", "setup.py") })
                add("Python", "Use a project virtual environment and the repository's dependency file.", "python3")
            if ("Cargo.toml" in names) add("Rust", "Check the requested toolchain and native linker before cargo test.", "cargo", "rustc")
            if ("go.mod" in names) add("Go", "Check the Go version in go.mod before go test ./...", "go")
            if ("CMakeLists.txt" in names) add("CMake", "Configure in a separate build directory and check the selected compiler.", "cmake")
            if ("Makefile" in names) add("Make", "Inspect build targets and compiler requirements first.", "make")
            if ("pom.xml" in names) add("Maven", "Use the project wrapper when available.", *if ("mvnw" in names) arrayOf("java") else arrayOf("java", "mvn"))
            if ("CMakeLists.txt" in names || "Makefile" in names) {
                if (names.any { it.endsWith(".c") })
                    add("C", "Check the build's target architecture.", "cc / gcc / clang")
                if (names.any { it.substringAfterLast('.', "") in setOf("cpp", "cc", "cxx") })
                    add("C++", "Check the build's language standard.", "c++ / g++ / clang++")
            }
            val android = appFolder && Files.isDirectory(path.resolve("app/src"), NOFOLLOW_LINKS) &&
                Files.isDirectory(path.resolve("app/src/main"), NOFOLLOW_LINKS) &&
                Files.isRegularFile(path.resolve("app/src/main/AndroidManifest.xml"), NOFOLLOW_LINKS)
            if (android) {
                add("Android", "Use Orion Build & Run from this folder. The Android kit is separate from Ubuntu PATH.")
            } else if (names.any { it == "gradlew" || it == "settings.gradle" || it == "settings.gradle.kts" }) {
                add("Gradle", "Inspect settings and the wrapper. For Android use Orion Build & Run.", "java")
            }
            children.sortedBy { it.fileName.toString() }.forEach { dirs.add(it to depth + 1) }
        }
        return Inventory(modules, limited || dirs.isNotEmpty(), folders)
    }
}
