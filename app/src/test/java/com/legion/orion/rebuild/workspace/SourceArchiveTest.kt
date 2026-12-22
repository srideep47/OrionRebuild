package com.legion.orion.rebuild.workspace

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourceArchiveTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun shareSkipsSecretsAtEveryDepth() = runBlocking {
        val files = listOf(".env", "app/.ENV.production", "sub/.git/config", "a/sign.jks", ".ssh/id_ed25519",
            ".orion-trash/old", "src/local.properties", ".npmrc", "server/secrets.json", "app/dev.env")
        (files + listOf("src/main.kt", ".gitignore", "images/env.png")).forEach {
            root.root.resolve(it).apply { requireNotNull(parentFile).mkdirs(); writeText(it) }
        }
        val output = ByteArrayOutputStream()
        assertEquals(files.size, SourceArchive.write(root.root.toPath(), output))
        val actual = ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.map { entry ->
                assertEquals(entry.name, zip.readBytes().decodeToString())
                entry.name
            }.toSet()
        }
        assertEquals(setOf("src/main.kt", ".gitignore", "images/env.png"), actual)
    }
}
