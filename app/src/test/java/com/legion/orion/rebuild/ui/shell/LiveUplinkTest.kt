package com.legion.orion.rebuild.ui.shell

import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class LiveUplinkTest {
    private class Socket : WebSocket {
        var queued = 0L
        var reject = false
        override fun queueSize() = queued
        override fun send(text: String): Boolean {
            if (reject) return false
            queued += text.toByteArray().size
            return true
        }
        override fun request(): Request = error("No network")
        override fun send(bytes: ByteString): Boolean = error("Unexpected binary")
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {}
    }

    @Test fun exactEncodedBoundaryReservesSpeechAndRejectsOverflow() {
        val socket = Socket()
        val link = LiveUplink(socket)
        val message = LiveWire.media(true, ByteArray(LiveUplink.JPEG_LIMIT) { -1 })
        assertEquals(message.toByteArray().size, message.length)
        socket.queued = LiveUplink.VIDEO_LIMIT - message.length + 1
        val before = socket.queued
        assertEquals(FrameState.Throttled, link.video(message))
        assertEquals(before, socket.queued)
        socket.queued--
        assertEquals(FrameState.Queued, link.video(message))
        assertEquals(LiveUplink.VIDEO_LIMIT, socket.queued)
        assertTrue(link.send("a".repeat(48_000)))
        assertEquals(LiveUplink.LIMIT, socket.queued)
        assertFalse(link.send("a"))
    }

    @Test fun backlogSkipsImagesButClosedSocketFails() {
        val socket = Socket()
        val link = LiveUplink(socket)
        socket.queued = LiveUplink.VIDEO_BACKLOG
        assertEquals(FrameState.Throttled, link.video("video"))
        assertEquals(LiveUplink.VIDEO_BACKLOG, socket.queued)
        assertTrue(link.send("audio"))
        socket.queued = 0
        socket.reject = true
        assertFalse(link.send("audio"))
        assertNull(link.video("video"))
    }
}
