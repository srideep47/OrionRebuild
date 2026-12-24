package com.legion.orion.rebuild.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lets Orion's own assistant read and use other apps, after the owner turns it on in Android's accessibility settings.
 * It does nothing by itself: no command, no reading. While it works, a bar with Stop stays on top of every app.
 */
class OrionDeviceService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val unit by lazy { resources.displayMetrics.density }
    private val windowsOverlay by lazy { getSystemService(WindowManager::class.java) }
    private var bar: LinearLayout? = null
    private var barText: TextView? = null
    private var card: View? = null
    private val quiet = Runnable { hideBar(); watch(false) }
    internal var changedAt = 0L
        private set

    override fun onServiceConnected() { active = this; watch(false) }
    override fun onUnbind(intent: Intent?): Boolean { release(); return super.onUnbind(intent) }
    override fun onDestroy() { release(); super.onDestroy() }
    override fun onInterrupt() = Unit
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        changedAt = SystemClock.uptimeMillis()
        // Orion has its own Stop buttons, so the bar is only for other apps.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && bar != null)
            bar?.visibility = if (front() == packageName) View.GONE else View.VISIBLE
    }

    private fun release() {
        if (active === this) active = null
        main.removeCallbacks(quiet)
        hideBar()
        card?.let { runCatching { windowsOverlay.removeView(it) } }
        card = null
    }

    /** Listening to every change costs battery, so it happens only while Orion works in an app. */
    private fun watch(on: Boolean) {
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            if (on) AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED else 0
        info.flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        serviceInfo = info
    }

    /** The app the owner is looking at. Keyboards, the status bar and Orion's own bar do not count. */
    internal fun root(): AccessibilityNodeInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val shown = apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive } ?: apps.maxByOrNull { it.layer }
        return shown?.root ?: rootInActiveWindow
    }
    internal fun front(): String = root()?.packageName?.toString().orEmpty()

    internal fun working(app: String, stop: () -> Unit) {
        watch(true)
        main.removeCallbacks(quiet)
        main.postDelayed(quiet, 45_000)
        val label = "Orion is using $app"
        barText?.let { it.text = label; return }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(0xF2111318.toInt(), 24f, 0x33FFFFFF)
            setPadding(px(16), px(4), px(4), px(4))
            elevation = 8 * unit
        }
        barText = TextView(this).apply { text = label; setTextColor(0xFFE8EAF0.toInt()); textSize = 13.5f; maxLines = 1 }
        row.addView(barText)
        row.addView(button("Stop", 0xFFE5484D.toInt(), Color.WHITE) { stop() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(14)
        })
        val place = overlay().apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = px(40) }
        if (runCatching { windowsOverlay.addView(row, place) }.isFailure) { barText = null; return }
        bar = row
        row.alpha = 0f; row.translationY = -12 * unit
        row.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
    }

    internal fun hideBar() {
        bar?.let { runCatching { windowsOverlay.removeView(it) } }
        bar = null; barText = null
    }

    /** A question on top of whatever app is open. No answer means no. */
    internal suspend fun ask(title: String, detail: String, answers: List<String>): String? {
        card?.let { runCatching { windowsOverlay.removeView(it) } }
        val reply = CompletableDeferred<String?>()
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pill(0xFF16181F.toInt(), 26f, 0x33FFFFFF)
            setPadding(px(20), px(18), px(20), px(14))
            elevation = 16 * unit
            // Another app's overlay must not be able to trick the owner into pressing Allow.
            filterTouchesWhenObscured = true
        }
        sheet.addView(TextView(this).apply { text = title; setTextColor(Color.WHITE); textSize = 18f })
        sheet.addView(TextView(this).apply { text = detail; setTextColor(0xFFA9AFBD.toInt()); textSize = 14.5f; setPadding(0, px(6), 0, px(14)) })
        (answers + "No").forEachIndexed { index, answer ->
            sheet.addView(button(answer, if (index == 0) 0xFFA9C7FF.toInt() else 0xFF262A33.toInt(), if (index == 0) 0xFF0B1220.toInt() else Color.WHITE) {
                reply.complete(answer.takeIf { it != "No" })
            }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(48)).apply { topMargin = px(8) } })
        }
        val width = minOf(resources.displayMetrics.widthPixels - px(24), px(440))
        val place = overlay().apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = px(20); this.width = width }
        if (runCatching { windowsOverlay.addView(sheet, place) }.isFailure) return null
        card = sheet
        sheet.alpha = 0f; sheet.translationY = 40 * unit
        sheet.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator(1.6f)).start()
        return try { withTimeoutOrNull(90_000) { reply.await() } } finally {
            runCatching { windowsOverlay.removeView(sheet) }
            if (card === sheet) card = null
        }
    }

    internal fun dismissQuestion() {
        card?.let { runCatching { windowsOverlay.removeView(it) } }
        card = null
    }

    /** Waits until the app has stopped changing, so the next reading is not half a screen. */
    internal suspend fun settle(atLeast: Long = 250, most: Long = 3_000) {
        val started = SystemClock.uptimeMillis()
        delay(atLeast)
        while (SystemClock.uptimeMillis() - changedAt < 300 && SystemClock.uptimeMillis() - started < most) delay(80)
    }

    internal suspend fun picture(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val done = CompletableDeferred<Bitmap?>()
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val copy = runCatching { Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                shot.hardwareBuffer.close()
                done.complete(copy)
            }
            override fun onFailure(errorCode: Int) { done.complete(null) }
        })
        return withTimeoutOrNull(4_000) { done.await() }
    }

    private fun px(dp: Int) = (dp * unit).toInt()
    private fun overlay() = WindowManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
    private fun pill(color: Int, radius: Float, edge: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * unit; setStroke(maxOf(1, (unit * .7f).toInt()), edge) }
    private fun button(label: String, fill: Int, ink: Int, press: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(ink); textSize = 15f; gravity = Gravity.CENTER
        background = pill(fill, 20f, 0)
        minHeight = px(40); setPadding(px(18), 0, px(18), 0)
        isClickable = true; filterTouchesWhenObscured = true
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40))
        setOnClickListener { press() }
    }

    companion object {
        internal var active: OrionDeviceService? = null
            private set
        fun enabled(context: Context): Boolean {
            val mine = ComponentName(context, OrionDeviceService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
