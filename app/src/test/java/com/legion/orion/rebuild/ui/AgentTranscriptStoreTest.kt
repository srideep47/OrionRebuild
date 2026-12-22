package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.SecretBox
import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val testKey = KeyGenerator.getInstance("AES").generateKey()
internal val testBox = SecretBox { testKey }
internal fun testTranscriptStore(dir: File) = AgentTranscriptStore(dir, testBox)

class AgentTranscriptStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val target get() = tmp.root.resolve("agent-transcripts/demo.json")
    private val store get() = testTranscriptStore(tmp.root)
    private val messages = listOf(UserMessage("one", "private question"), AgentText("two", "private answer", false))
    private val legacy = """[{"user":true,"text":"private question"},{"user":false,"text":"private answer"}]"""

    @Test fun legacyMigratesWithoutLosingContents() {
        target.parentFile!!.mkdirs()
        target.writeText(legacy)
        repeat(2) { assertEquals(messages.map { it.messageText() }, store.read("demo").map { it.messageText() }) }
        assertTrue(target.readText().startsWith("ORION-CHAT-1\n"))
        assertFalse(target.readText().contains("private"))
    }

    @Test fun wrongKeySwappedOrDamagedFileCannotBeOverwritten() {
        store.save("demo", messages)
        val other = KeyGenerator.getInstance("AES").generateKey()
        fun refused(reader: AgentTranscriptStore) {
            val before = target.readBytes()
            assertThrows(TranscriptUnavailable::class.java) { reader.read("demo") }
            assertThrows(TranscriptUnavailable::class.java) { reader.save("demo", messages.take(1)) }
            assertArrayEquals(before, target.readBytes())
        }
        refused(AgentTranscriptStore(tmp.root, SecretBox { other }))
        store.save("other", messages)
        target.writeBytes(target.resolveSibling("other.json").readBytes())
        refused(store)
        for (bad in listOf("", "[", "[".repeat(20_000), legacy + "junk", """[{"type":"permission"}]""", """[{"type":"unknown"}]""")) {
            target.writeText(bad)
            refused(store)
        }
    }

    @Test fun interruptedPublicationPreservesBothFormats() {
        val broken = AgentTranscriptStore(tmp.root, testBox) { temp, _ ->
            assertFalse(temp.readText().contains("private"))
            throw IOException("publication failed")
        }
        target.parentFile!!.mkdirs()
        target.writeText(legacy)
        assertEquals(2, broken.read("demo").size)
        assertEquals(legacy, target.readText())
        store.read("demo")
        val encrypted = target.readBytes()
        assertThrows(IOException::class.java) { broken.save("demo", messages.take(1)) }
        assertArrayEquals(encrypted, target.readBytes())
        assertEquals(listOf(target), target.parentFile!!.listFiles()!!.toList())
    }

    @Test fun lockedKeyDoesNotPreventLegacyReadingOrExposeNewPlaintext() {
        val locked = AgentTranscriptStore(tmp.root, SecretBox { error("locked") })
        target.parentFile!!.mkdirs()
        target.writeText(legacy)
        assertEquals(2, locked.read("demo").size)
        assertThrows(IllegalStateException::class.java) { locked.save("demo", messages) }
        assertEquals(legacy, target.readText())
        assertThrows(IllegalStateException::class.java) { locked.save("new", messages) }
        assertFalse(target.resolveSibling("new.json").exists())
    }

    @Test fun transientOnlyAndOversizedInputsPreserveExistingHistory() {
        store.save("demo", messages)
        val original = target.readBytes()
        store.save("demo", listOf(PermissionItem("p", "Approval", emptyList()), UserMessage("q", "later", true)))
        assertArrayEquals(original, target.readBytes())
        java.io.RandomAccessFile(target, "rw").use { it.setLength(13L * 1024 * 1024) }
        assertThrows(TranscriptUnavailable::class.java) { store.save("demo", messages) }
        assertEquals(13L * 1024 * 1024, target.length())
    }

    @Test fun retentionCountsEscapedNestedUtf8AndKeepsNewest() {
        val text = "\u20ac\n\"".repeat(200)
        val plan = PlanItem("plan", List(100) { text to "pending" })
        val newest = "\ud83d\ude80" + "x".repeat(31_999)
        val raw = TranscriptCodec.encode(List(35) { plan } + AgentText("last", newest, false) +
            UserMessage("queue", "not sent", queued = true))!!
        assertTrue(raw.toByteArray().size <= TranscriptCodec.MAX_BYTES)
        val result = TranscriptCodec.decode(raw)
        assertTrue(result.size in 2..35)
        assertEquals("x".repeat(31_999), result.last().messageText())
    }
}
