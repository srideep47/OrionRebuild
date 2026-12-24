package com.legion.orion.rebuild.ui.shell

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Small pictures of windows as they last looked, for All windows. Taken by the graphics chip from the frame that is
 * already on screen, so leaving a window costs nothing extra to draw. Kept in memory only, never on disk.
 */
internal object WindowShots {
    private const val KEEP = 24
    private const val SMALLER = 3
    private val main = Handler(Looper.getMainLooper())
    private val shots = mutableStateMapOf<String, ImageBitmap>()
    private val order = ArrayDeque<String>()
    private val places = HashMap<String, Rect>()

    operator fun get(id: String): ImageBitmap? = shots[id]
    fun placed(id: String, left: Int, top: Int, right: Int, bottom: Int) { places[id] = Rect(left, top, right, bottom) }

    fun take(window: Window, ids: Collection<String>) {
        val view = window.peekDecorView() ?: return
        if (!view.isAttachedToWindow || view.width == 0) return
        ids.forEach { id ->
            val place = Rect(places[id] ?: return@forEach)
            if (!place.intersect(0, 0, view.width, view.height) || place.width() < 120 || place.height() < 120) return@forEach
            val picture = Bitmap.createBitmap(place.width() / SMALLER, place.height() / SMALLER, Bitmap.Config.RGB_565)
            runCatching {
                PixelCopy.request(window, place, picture, { result -> if (result == PixelCopy.SUCCESS) keep(id, picture.asImageBitmap()) }, main)
            }
        }
    }

    private fun keep(id: String, picture: ImageBitmap) {
        order.remove(id)
        order.addLast(id)
        shots[id] = picture
        while (order.size > KEEP) shots.remove(order.removeFirst())
    }

    /** Closed windows are forgotten, and everything goes when Android runs low. */
    fun retain(open: Set<String>) {
        (order.toList() - open).forEach { order.remove(it); shots.remove(it) }
        places.keys.retainAll(open)
    }
    fun clear() { order.clear(); shots.clear() }
}
