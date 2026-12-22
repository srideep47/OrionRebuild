package com.legion.orion.rebuild.workspace

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectDoctorTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun touch(path: String) = File(tmp.root, path).apply {
        requireNotNull(parentFile).mkdirs()
        writeText("private string that must not appear in output")
    }

    @Test fun detectsNestedProjectsWithoutReadingManifestContents() {
        listOf("package.json", "pnpm-lock.yaml", "api/requirements.txt", "apps/demo/app/src/main/AndroidManifest.xml",
            "node_modules/vendor/Cargo.toml", ".git/go.mod", ".env", "target/release/Makefile").forEach(::touch)
        val inventory = ProjectDoctor.scan(tmp.root)
        assertEquals(listOf("JavaScript / TypeScript", "Python", "Android"), inventory.modules.map { it.stack })
        val report = ProjectDoctor.Report(inventory, setOf("node", "python3"), 3, true)
        assertEquals(listOf("pnpm"), report.missing(inventory.modules.first()))
        assertEquals(3, report.json().getInt("recommendedWorkers"))
        assertFalse(report.json().toString().contains("private string"))
        assertEquals(1, ProjectDoctor.scan(tmp.root, false).modules.size)
    }

    @Test fun conflictingLockfilesDoNotPickAProvider() {
        listOf("package.json", "yarn.lock", "package-lock.json").forEach(::touch)
        val entry = ProjectDoctor.scan(tmp.root).modules.single()
        assertEquals(listOf("node"), entry.requires)
        assertTrue(entry.hint.contains("Multiple"))
    }

    @Test fun checksCompilersOnlyWhenSourcesExistAndAcceptsAlternatives() {
        listOf("Makefile", "demo.c", "demo.cpp", "tools/Makefile").forEach(::touch)
        val inventory = ProjectDoctor.scan(tmp.root)
        val report = ProjectDoctor.Report(inventory, setOf("make", "clang++"), 2, false)
        assertEquals(listOf("Make", "C", "C++", "Make"), inventory.modules.map { it.stack })
        assertEquals(listOf("cc / gcc / clang"), inventory.modules.flatMap(report::missing))
    }

    @Test fun boundedAndStableWithLargeWorkspace() {
        repeat(52) { touch("p$it/Cargo.toml") }
        val report = ProjectDoctor.scan(tmp.root)
        assertEquals(48, report.modules.size)
        assertTrue(report.limited)
        assertEquals(report, ProjectDoctor.scan(tmp.root))
    }
}
