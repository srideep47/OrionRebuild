package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RfbFrameDemandTest {
    private val requests = mutableListOf<Boolean>()
    private val frames = RfbFrameDemand { requests.add(it) }

    @Test
    fun foregroundDoesNotDuplicateAnOutstandingFrame() {
        frames.setConnected(true)
        assertTrue(requests.isEmpty())
        frames.setVisible(true)
        frames.setVisible(false)
        frames.setVisible(true)
        assertEquals(listOf(false), requests)
        frames.received(refresh = false)
        assertEquals(listOf(false, true), requests)
    }

    @Test
    fun refreshesTheFramebufferAfterDiscardingAHiddenFrame() {
        frames.setVisible(true)
        frames.setConnected(true)
        frames.received(refresh = false)
        frames.setVisible(false)
        frames.received(refresh = true)
        assertEquals(listOf(false, true), requests)
        frames.setVisible(true)
        assertEquals(listOf(false, true, false), requests)
    }

    @Test
    fun suspensionSurvivesReconnectWithoutRenderingAndCloseStopsRequests() {
        frames.setVisible(true)
        frames.setConnected(true)
        frames.setVisible(false)
        frames.setConnected(false)
        frames.setConnected(true)
        assertEquals(listOf(false), requests)
        frames.setVisible(true)
        assertEquals(listOf(false, false), requests)
        frames.close()
        frames.received(refresh = false)
        assertFalse(frames.awaitVisibility())
        assertEquals(listOf(false, false), requests)
    }
}
