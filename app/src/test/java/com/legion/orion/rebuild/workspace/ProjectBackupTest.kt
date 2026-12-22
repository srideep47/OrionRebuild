package com.legion.orion.rebuild.workspace

import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val password = "mock backup fixture".toCharArray()
    private val commands = ProjectCommands("make -j2", "./hello")
    private fun archive(): ByteArray = runBlocking {
        val root = tmp.newFolder()
        File(root, ".git/objects").mkdirs()
        File(root, ".env").writeText("SYNTHETIC_PRIVATE_VALUE")
        File(root, "two.bin").writeBytes(ByteArray(2_100_000) { it.toByte() })
        val output = ByteArrayOutputStream()
        ProjectBackup.save(Project("fixture", "example", root), commands, password, output)
        output.toByteArray()
    }

    @Test fun transferAcrossSegmentsPreservesPrivateFilesAndCommands() {
        val bytes = archive()
        assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("SYNTHETIC_PRIVATE_VALUE"))
        val dest = tmp.newFolder()
        assertEquals(commands, runBlocking { ProjectBackup.restore(dest, password, bytes.inputStream()) })
        assertTrue(File(dest, ".git/objects").isDirectory)
        assertEquals("SYNTHETIC_PRIVATE_VALUE", File(dest, ".env").readText())
        assertArrayEquals(ByteArray(2_100_000) { it.toByte() }, File(dest, "two.bin").readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ProjectBackup.restore(dest, password, bytes.inputStream()) }
        }
    }

    @Test fun rejectsCorruptionTruncationAndWrongKey() {
        val bytes = archive()
        for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes.clone().also { it[155] = it[155].inc() }, bytes)) {
            val key = if (bad === bytes) "wrong passphrase".toCharArray() else password
            assertThrows(java.io.IOException::class.java) {
                runBlocking { ProjectBackup.restore(tmp.newFolder(), key, bad.inputStream()) }
            }
        }
    }
}
