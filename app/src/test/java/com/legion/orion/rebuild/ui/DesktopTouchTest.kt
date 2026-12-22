package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopTouchTest {
    private val sent = mutableListOf<String>()
    private var near = false
    private val touch = DesktopTouch(10f, 20f, object : DesktopTouch.Output {
        override fun mouse(x: Float, y: Float, buttons: Int) { sent += "${x.toInt()},${y.toInt()}:$buttons" }
        override fun wheel(x: Float, y: Float, up: Boolean) { sent += if (up) "up" else "down" }
        override fun zoom(factor: Float, x: Float, y: Float) { sent += "zoom" }
        override fun pan(dx: Float, dy: Float) { sent += "pan ${dx.toInt()},${dy.toInt()}" }
        override val zoomed get() = near
    })

    @Test fun `a tap clicks where the finger landed`() {
        touch.down(50f, 60f)
        touch.move(53f, 62f)
        touch.up(53f, 62f)
        assertEquals(listOf("50,60:0", "50,60:1", "50,60:0"), sent)
    }

    @Test fun `a drag starts at the first point`() {
        touch.down(0f, 0f)
        touch.move(30f, 0f)
        touch.up(40f, 0f)
        assertEquals(listOf("0,0:0", "0,0:1", "30,0:1", "40,0:0"), sent)
    }

    @Test fun `holding still is one right click`() {
        touch.down(5f, 5f)
        assertTrue(touch.hold())
        assertFalse(touch.hold())
        touch.move(90f, 90f)
        touch.up(90f, 90f)
        assertEquals(listOf("5,5:0", "5,5:4", "5,5:0"), sent)
    }

    @Test fun `two fingers tapping never presses the left button`() {
        touch.down(5f, 5f)
        touch.second(20f, 5f, 30f)
        touch.oneLeft()
        touch.up(5f, 5f)
        assertEquals(listOf("5,5:0", "5,5:4", "5,5:0"), sent)
    }

    @Test fun `two fingers scroll in steps and pan when zoomed in`() {
        touch.down(5f, 5f)
        touch.second(20f, 100f, 30f)
        touch.moveTwo(20f, 145f, 30f)
        touch.moveTwo(20f, 100f, 30f)
        touch.oneLeft()
        touch.up(5f, 5f)
        assertEquals(listOf("5,5:0", "up", "up", "down", "down"), sent)
        sent.clear()
        near = true
        touch.down(5f, 5f)
        touch.second(20f, 100f, 30f)
        touch.moveTwo(20f, 145f, 30f)
        assertEquals(listOf("5,5:0", "pan 0,45"), sent)
    }

    @Test fun `pinching zooms the picture`() {
        touch.down(5f, 5f)
        touch.second(20f, 20f, 100f)
        touch.moveTwo(20f, 20f, 160f)
        assertEquals(listOf("5,5:0", "zoom", "pan 0,0"), sent)
    }

    @Test fun `in 3D two fingers orbit and let go of the button`() {
        touch.threeD = true
        touch.down(5f, 5f)
        touch.second(20f, 20f, 100f)
        touch.moveTwo(60f, 20f, 100f)
        touch.oneLeft()
        touch.up(5f, 5f)
        assertEquals(listOf("5,5:0", "20,20:2", "60,20:2", "60,20:0"), sent)
    }

    @Test fun `a second finger or a cancel ends a drag cleanly`() {
        touch.down(0f, 0f)
        touch.move(30f, 0f)
        touch.second(40f, 0f, 50f)
        touch.moveTwo(40f, 90f, 50f)
        touch.oneLeft()
        touch.up(0f, 0f)
        assertEquals("30,0:0", sent.last())
        sent.clear()
        touch.down(0f, 0f)
        touch.move(30f, 0f)
        touch.cancel()
        assertEquals("30,0:0", sent.last())
    }

    @Test fun `a chosen button is used once`() {
        touch.nextButton = 4
        touch.down(1f, 1f)
        touch.up(1f, 1f)
        assertEquals("1,1:4", sent[1])
        assertEquals(0, touch.nextButton)
    }
}
