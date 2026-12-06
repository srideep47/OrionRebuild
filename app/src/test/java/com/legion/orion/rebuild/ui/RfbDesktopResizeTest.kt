package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class RfbDesktopResizeTest {
    private val serverSize = DesktopResolution(800, 832)
    private val screen = RfbScreen(id = 17, flags = 3)
    private val messages = mutableListOf<ByteArray>()
    private val negotiation = RfbDesktopResize { messages.add(it) }

    @Test
    fun requestsTheViewportOnlyAfterTheServerAdvertisesItsScreen() {
        negotiation.viewportChanged(720, 1332)
        assertTrue(messages.isEmpty())
        negotiation.layoutReceived(serverSize, screen, reply = false, accepted = true)

        val message = ByteBuffer.wrap(messages.single())
        assertEquals(251, message.get().toInt() and 255)
        assertEquals(0, message.get().toInt())
        assertEquals(720, message.short.toInt())
        assertEquals(1332, message.short.toInt())
        assertEquals(1, message.get().toInt())
        assertEquals(0, message.get().toInt())
        assertEquals(screen.id, message.int)
        assertEquals(0, message.short.toInt())
        assertEquals(0, message.short.toInt())
        assertEquals(720, message.short.toInt())
        assertEquals(1332, message.short.toInt())
        assertEquals(screen.flags, message.int)
        assertEquals(0, message.remaining())
    }

    @Test
    fun sendsOnlyTheLatestSizeAfterTheOutstandingRequestCompletes() {
        negotiation.layoutReceived(serverSize, screen, reply = false, accepted = true)
        negotiation.viewportChanged(720, 1332)
        negotiation.viewportChanged(640, 600)
        negotiation.viewportChanged(640, 500)
        assertEquals(1, messages.size)

        negotiation.layoutReceived(DesktopResolution(720, 1332), screen, reply = true, accepted = true)
        assertEquals(2, messages.size)
        assertEquals(500, ByteBuffer.wrap(messages.last()).getShort(4).toInt())
    }

    @Test
    fun fallsBackAfterRejectionAndRetriesAfterReconnect() {
        negotiation.viewportChanged(720, 1332)
        negotiation.layoutReceived(serverSize, screen, reply = false, accepted = true)
        negotiation.layoutReceived(DesktopResolution(0, 0), null, reply = true, accepted = false)
        negotiation.layoutReceived(serverSize, screen, reply = false, accepted = true)
        assertEquals(1, messages.size)

        negotiation.disconnected()
        negotiation.layoutReceived(serverSize, screen, reply = false, accepted = true)
        assertEquals(2, messages.size)
    }

    @Test
    fun keepsTheAspectRatioWhenLimitingALargeMonitor() {
        assertEquals(DesktopResolution(720, 1332), DesktopResolution.fit(720, 1332))
        val limited = DesktopResolution.fit(7680, 4320)
        assertTrue(limited.supported)
        assertEquals(16.0 / 9, limited.width.toDouble() / limited.height, 0.002)
    }
}
