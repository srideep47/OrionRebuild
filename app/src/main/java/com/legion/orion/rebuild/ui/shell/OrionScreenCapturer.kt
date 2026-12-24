package com.legion.orion.rebuild.ui.shell

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Lightweight screenshot & UI-capture coordinator used by both:
 * 1) User "Screen share / capture" in Agent Chat composer
 * 2) AI Agent `orionctl screenshot` visual verification pipeline
 *
 * Keeps zero heavy bitmaps resident in memory when idle.
 */
internal object OrionScreenCapturer {
    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    @Volatile
    private var webViewProvider: ((String) -> WebView?)? = null
    private val captureLock = Mutex()

    fun attachActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun registerWebViewLookup(provider: (String) -> WebView?): () -> Unit {
        webViewProvider = provider
        return { if (webViewProvider === provider) webViewProvider = null }
    }

    /** Captures the live Activity window via hardware-accelerated PixelCopy into [dest]. */
    suspend fun captureAppWindow(dest: File): Result<Pair<Int, Int>> = captureLock.withLock {
        withContext(Dispatchers.Main) { copyAppWindow(dest) }
    }

    private suspend fun copyAppWindow(dest: File): Result<Pair<Int, Int>> {
        val activity = activityRef?.get() ?: return Result.failure(IllegalStateException("Orion window is not active."))
        if (!activity.hasWindowFocus()) return Result.failure(IllegalStateException("Bring Orion to the foreground."))
        val window = activity.window ?: return Result.failure(IllegalStateException("Android window unavailable."))
        val decor = window.decorView
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) {
            return Result.failure(IllegalStateException("App surface has not laid out yet."))
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            // PixelCopy owns the buffer until its callback. Recycle it only after that callback.
            val copyResult = suspendCoroutine<Int> { cont ->
                val handler = Handler(Looper.getMainLooper())
                try {
                    PixelCopy.request(window, bitmap, { result -> cont.resume(result) }, handler)
                } catch (_: IllegalArgumentException) {
                    cont.resume(PixelCopy.ERROR_SOURCE_INVALID)
                }
            }
            return if (copyResult == PixelCopy.SUCCESS) saveBitmap(bitmap, dest)
            else Result.failure(IllegalStateException("PixelCopy failed (code $copyResult)."))
        } finally {
            bitmap.recycle()
        }
    }

    /** Capture only the requested visible preview. Never fall back to the whole desktop. */
    suspend fun capturePreviewWebView(dest: File, windowId: String): Result<Pair<Int, Int>> = captureLock.withLock {
        withContext(Dispatchers.Main) {
            val webView = webViewProvider?.invoke(windowId)
            if (webView == null || webView.width <= 0 || webView.height <= 0) {
                return@withContext Result.failure(IllegalStateException("Open this project preview before capturing it."))
            }
            draw(webView, dest)
        }
    }

    /** A page an agent uses in the background can be captured without bringing it to the front. */
    suspend fun captureView(dest: File, view: WebView): Result<Pair<Int, Int>> = captureLock.withLock {
        withContext(Dispatchers.Main) { draw(view, dest) }
    }

    private suspend fun draw(webView: WebView, dest: File): Result<Pair<Int, Int>> {
            if (webView.width <= 0 || webView.height <= 0) return Result.failure(IllegalStateException("The page has no size yet."))
            val bitmap = Bitmap.createBitmap(webView.width, webView.height, Bitmap.Config.ARGB_8888)
            try {
                runCatching { webView.draw(android.graphics.Canvas(bitmap)) }.exceptionOrNull()?.let {
                    return Result.failure(it)
                }
                if (bitmap.isOneColour()) return Result.failure(IllegalStateException(
                    "The picture came out empty. Bring the page to the front with orionctl browser show and try again."))
                return saveBitmap(bitmap, dest)
            } finally {
                bitmap.recycle()
            }
    }

    private fun Bitmap.isOneColour(): Boolean {
        val first = getPixel(0, 0)
        for (y in 0 until height step 6) for (x in 0 until width step 6) if (getPixel(x, y) != first) return false
        return true
    }

    private suspend fun saveBitmap(bitmap: Bitmap, dest: File): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        try {
            dest.parentFile?.mkdirs()
            val w = bitmap.width
            val h = bitmap.height
            val output = Files.newOutputStream(dest.toPath(), CREATE_NEW)
            try {
                output.buffered().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)) }
            } catch (failure: Exception) {
                dest.delete()
                throw failure
            }
            Result.success(w to h)
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
