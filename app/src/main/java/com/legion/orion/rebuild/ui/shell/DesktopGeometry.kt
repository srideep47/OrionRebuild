package com.legion.orion.rebuild.ui.shell

internal data class DesktopBounds(val x: Float, val y: Float, val width: Float, val height: Float)

internal enum class DeskLayoutMode(val label: String, val summary: String) {
    Auto("Auto", "Adapts to display width and orientation"),
    Phone("Phone", "Full-screen & stacked split tuned for touch"),
    Desk("Desk Layout", "Floating windows & Dock even when mirroring to a monitor"),
}

/** Geometry uses the available desktop area in dp, independently of the display it is on. */
internal data class DesktopArea(val width: Float, val height: Float, val forceDesk: Boolean = false) {
    val compact: Boolean get() = !forceDesk && width < 600f
    val stacked: Boolean get() = height > width
    val iconSize: Float get() = if (forceDesk && width < 600f) 52f else (46f + width / 30f).coerceIn(48f, 68f)

    fun fit(bounds: DesktopBounds): DesktopBounds {
        val w = bounds.width.coerceIn(minOf(200f, width), width)
        val h = bounds.height.coerceIn(minOf(160f, height), height)
        return DesktopBounds(bounds.x.coerceIn(0f, width - w), bounds.y.coerceIn(0f, height - h), w, h)
    }

    /** Resizes [bounds] from any combination of edges while anchoring opposite edges within the desktop area. */
    fun resize(
        bounds: DesktopBounds,
        dx: Float,
        dy: Float,
        resizeLeft: Boolean = false,
        resizeTop: Boolean = false,
        resizeRight: Boolean = false,
        resizeBottom: Boolean = false,
    ): DesktopBounds {
        val minW = minOf(200f, width)
        val minH = minOf(160f, height)
        var left = bounds.x
        var top = bounds.y
        var right = (bounds.x + bounds.width).coerceAtMost(width)
        var bottom = (bounds.y + bounds.height).coerceAtMost(height)
        if (resizeLeft) left = (left + dx).coerceIn(0f, (right - minW).coerceAtLeast(0f))
        if (resizeRight) right = (right + dx).coerceIn((left + minW).coerceAtMost(width), width)
        if (resizeTop) top = (top + dy).coerceIn(0f, (bottom - minH).coerceAtLeast(0f))
        if (resizeBottom) bottom = (bottom + dy).coerceIn((top + minH).coerceAtMost(height), height)
        return fit(DesktopBounds(left, top, right - left, bottom - top))
    }

    fun floating(ui: Map<String, String>): DesktopBounds {
        val w = ui.number("widthShare")?.let { width * it } ?: ui.number("w")
            ?: if (forceDesk && width < 600f) minOf(width * .90f, 520f) else minOf(width * .86f, 900f)
        val h = ui.number("heightShare")?.let { height * it } ?: ui.number("h")
            ?: if (forceDesk && height > width) minOf(height * .56f, 640f) else minOf(height * .76f, 720f)
        val size = fit(DesktopBounds(0f, 0f, w, h))
        val spareWidth = width - size.width
        val spareHeight = height - size.height
        val x = ui.number("leftShare")?.let { spareWidth * it } ?: ui.number("x") ?: spareWidth / 2
        val y = ui.number("topShare")?.let { spareHeight * it } ?: ui.number("y") ?: spareHeight / 3
        return fit(size.copy(x = x, y = y))
    }

    fun save(bounds: DesktopBounds): Map<String, String> {
        val fitted = fit(bounds)
        return mapOf(
            "leftShare" to share(fitted.x, width - fitted.width),
            "topShare" to share(fitted.y, height - fitted.height),
            "widthShare" to share(fitted.width, width),
            "heightShare" to share(fitted.height, height),
        )
    }

    fun minimumShare(stacked: Boolean): Float {
        val span = if (stacked) height else width
        val minimum = if (stacked) 184f else 260f
        return (minimum / span.coerceAtLeast(1f)).coerceIn(.20f, .5f)
    }

    fun splitShare(stacked: Boolean, fraction: Float): Float {
        val minimum = minimumShare(stacked)
        return (fraction.takeIf(Float::isFinite) ?: .5f).coerceIn(minimum, 1f - minimum)
    }

    fun tile(stacked: Boolean, first: Boolean, fraction: Float): DesktopBounds {
        val split = if (stacked) height * fraction else width * fraction
        return if (stacked) {
            if (first) DesktopBounds(0f, 0f, width, split) else DesktopBounds(0f, split, width, height - split)
        } else {
            if (first) DesktopBounds(0f, 0f, split, height) else DesktopBounds(split, 0f, width - split, height)
        }
    }

    fun keyboardTile(first: Boolean, focused: Boolean): DesktopBounds {
        val strip = minOf(42f, height / 2)
        val firstHeight = if (first == focused) height - strip else strip
        return if (first) DesktopBounds(0f, 0f, width, firstHeight)
        else DesktopBounds(0f, firstHeight, width, height - firstHeight)
    }

    private fun share(value: Float, span: Float) = (if (span > 0) value / span else .5f).toString()
}

private fun Map<String, String>.number(key: String) = get(key)?.toFloatOrNull()?.takeIf(Float::isFinite)
