package com.legion.orion.rebuild.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class OwnedCommandTest {
    private class FakeProcess(text: String) : Process() {
        private val source = ByteArrayInputStream(text.toByteArray())
        override fun getInputStream() = source
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun waitFor() = 7
        override fun exitValue() = 7
        override fun destroy() = Unit
    }

    @Test fun outputCapAndNonzeroStatus() {
        val text = "a".repeat(239999) + "\u03bb"
        assertEquals(ShellResult(7, text), FakeProcess(text).readCommandResult())
        assertEquals(ShellResult(7, text + "\n[Output truncated]"),
            FakeProcess(text + "x".repeat(900000)).readCommandResult())
    }

    @Test fun multibyteBoundaryAndExactLimit() {
        val output = CommandOutput()
        val text = "\u2605".repeat(240000)
        val bytes = text.toByteArray()
        output.append(bytes.copyOfRange(0, 8192))
        output.append(bytes.copyOfRange(8192, bytes.size))
        assertEquals(ShellResult(13, text), output.result(13))
        output.append("more".toByteArray())
        assertEquals(text + "\n[Output truncated]", output.result(0).output)
    }

    @Test fun boundedFloodPreservesLineEndingsAndNoTerminalFooter() {
        val output = CommandOutput()
        output.append("a\nb\r\n".toByteArray())
        assertEquals("a\nb\r\n", output.result(0).output)
        repeat(100) { output.append(ByteArray(16384) { 65 }) }
        assertEquals("a\nb\r\n" + "A".repeat(239995) + "\n[Output truncated]", output.result(0).output)
    }
}
