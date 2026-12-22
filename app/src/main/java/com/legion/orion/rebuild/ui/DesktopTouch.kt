package com.legion.orion.rebuild.ui

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Turns fingers into a mouse for a Linux screen.
 *
 * One finger taps and drags. Holding still, or tapping with two fingers, is a right click. Two fingers scroll, and
 * pinching zooms the picture. In 3D apps two fingers orbit instead, and pinching turns the wheel.
 *
 * The button goes down only once the finger moves or lifts, so a two-finger gesture never clicks first.
 */
internal class DesktopTouch(private val slop: Float, private val step: Float, private val out: Output) {
    interface Output {
        fun mouse(x: Float, y: Float, buttons: Int)
        fun wheel(x: Float, y: Float, up: Boolean)
        fun zoom(factor: Float, x: Float, y: Float)
        fun pan(dx: Float, dy: Float)
        val zoomed: Boolean
    }

    private enum class Mode { Idle, Waiting, Drag, Two, Slide, Pinch, Done }

    private var mode = Mode.Idle
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startSpan = 0f
    private var lastSpan = 0f
    private var travel = 0f

    /** Used for the next tap or drag instead of the left button. */
    var nextButton = 0
    var threeD = false

    /** True while a still finger could become a long press. */
    val waiting get() = mode == Mode.Waiting

    fun down(x: Float, y: Float) {
        mode = Mode.Waiting
        startX = x
        startY = y
        out.mouse(x, y, 0)
    }

    fun move(x: Float, y: Float) {
        if (mode == Mode.Waiting && hypot(x - startX, y - startY) > slop) {
            mode = Mode.Drag
            out.mouse(startX, startY, button)
        }
        if (mode == Mode.Drag) {
            out.mouse(x, y, button)
            lastX = x
            lastY = y
        }
    }

    /** The finger stayed where it was. Returns true if that was a right click. */
    fun hold(): Boolean {
        if (mode != Mode.Waiting) return false
        click(4)
        mode = Mode.Done
        return true
    }

    fun second(x: Float, y: Float, span: Float) {
        if (mode == Mode.Drag) out.mouse(lastX, lastY, 0)
        // A third finger, or one that comes back, does not start a new gesture.
        if (mode != Mode.Waiting && mode != Mode.Drag) return
        mode = if (mode == Mode.Waiting) Mode.Two else Mode.Done
        lastX = x
        lastY = y
        startSpan = span
        lastSpan = span
        travel = 0f
    }

    /** [x] and [y] are halfway between the fingers, [span] is how far apart they are. */
    fun moveTwo(x: Float, y: Float, span: Float) {
        if (mode == Mode.Two) {
            val slide = hypot(x - lastX, y - lastY)
            val pinch = abs(span - startSpan)
            if (maxOf(slide, pinch / 2) <= slop) return
            mode = if (pinch / 2 > slide) Mode.Pinch else Mode.Slide
            if (mode == Mode.Slide && threeD) out.mouse(lastX, lastY, 2)
        }
        when (mode) {
            Mode.Slide -> when {
                threeD -> out.mouse(x, y, 2)
                out.zoomed -> out.pan(x - lastX, y - lastY)
                else -> turn(y - lastY)
            }
            Mode.Pinch -> if (threeD) turn(span - lastSpan) else {
                if (lastSpan > 0f) out.zoom(span / lastSpan, x, y)
                out.pan(x - lastX, y - lastY)
            }
            else -> return
        }
        lastX = x
        lastY = y
        lastSpan = span
    }

    private fun turn(distance: Float) {
        travel += distance
        while (abs(travel) >= step) {
            out.wheel(startX, startY, travel > 0)
            travel -= if (travel > 0) step else -step
        }
    }

    /** One of two fingers lifted. */
    fun oneLeft() {
        if (mode == Mode.Two) click(4)
        if (mode == Mode.Slide && threeD) out.mouse(lastX, lastY, 0)
        if (mode != Mode.Idle) mode = Mode.Done
    }

    fun up(x: Float, y: Float) {
        when (mode) {
            Mode.Waiting -> click(button)
            Mode.Drag -> out.mouse(x, y, 0)
            else -> Unit
        }
        if (mode == Mode.Waiting || mode == Mode.Drag) nextButton = 0
        mode = Mode.Idle
    }

    fun cancel() {
        if (mode == Mode.Drag || mode == Mode.Slide && threeD) out.mouse(lastX, lastY, 0)
        mode = Mode.Idle
    }

    private val button get() = if (nextButton != 0) nextButton else 1

    private fun click(button: Int) {
        out.mouse(startX, startY, button)
        out.mouse(startX, startY, 0)
    }
}
