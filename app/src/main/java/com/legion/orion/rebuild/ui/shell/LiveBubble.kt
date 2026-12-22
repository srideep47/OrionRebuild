package com.legion.orion.rebuild.ui.shell

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import com.legion.orion.rebuild.shell.OngoingCall
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The call while another app is in front: one small light that breathes with the voices. A tap opens three
 * controls. Plain views, because Compose stops drawing for an activity that is not visible.
 */
internal class LiveBubble(private val context: Context, private val call: () -> OngoingCall?, private val level: () -> Float,
                          private val open: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val unit = context.resources.displayMetrics.density
    private var strip: LinearLayout? = null
    private var controls: List<View> = emptyList()
    private val place = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.BOTTOM or Gravity.END
        x = (14 * unit).toInt()
        y = (96 * unit).toInt()
    }

    fun show() {
        if (strip != null || !allowed(context) || call() == null) return
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        fun button(kind: Kind, label: String, size: Int, action: () -> Unit) = Light(kind).apply {
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams((size * unit).toInt(), (size * unit).toInt()).apply {
                marginEnd = (8 * unit).toInt(); gravity = Gravity.CENTER_VERTICAL }
            setOnClickListener { action() }
        }
        val end = button(Kind.End, "End call", 52) { call()?.end?.invoke(); hide() }
        val mute = button(Kind.Mic, "Mute or unmute", 52) { call()?.mute?.invoke(); refresh() }
        val back = button(Kind.Open, "Open Orion", 52) { open() }
        controls = listOf(end, mute, back).onEach { it.visibility = View.GONE }
        val light = button(Kind.Light, "Orion Live. Shows call controls", 62) { expand(controls.first().visibility != View.VISIBLE) }
        light.setOnTouchListener(Drag())
        controls.forEach(row::addView)
        row.addView(light)
        row.setOnTouchListener { _, event -> if (event.action == MotionEvent.ACTION_OUTSIDE) expand(false); false }
        if (runCatching { windows.addView(row, place) }.isFailure) return
        strip = row
        light.scaleX = .3f; light.scaleY = .3f; light.alpha = 0f
        light.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(OvershootInterpolator(1.4f)).start()
    }

    fun hide() {
        val row = strip ?: return
        strip = null
        controls = emptyList()
        runCatching { windows.removeView(row) }
    }

    private fun refresh() { strip?.let { row -> for (i in 0 until row.childCount) row.getChildAt(i).invalidate() } }

    private fun expand(show: Boolean) = controls.asReversed().forEachIndexed { index, view ->
        view.animate().cancel()
        if (show) {
            view.visibility = View.VISIBLE
            view.scaleX = .4f; view.scaleY = .4f; view.alpha = 0f; view.translationX = 30 * unit * (index + 1)
            view.animate().scaleX(1f).scaleY(1f).alpha(1f).translationX(0f).setStartDelay(index * 25L).setDuration(220)
                .setInterpolator(OvershootInterpolator(1.1f)).withEndAction(null).start()
        } else if (view.visibility == View.VISIBLE) view.animate().scaleX(.4f).scaleY(.4f).alpha(0f).translationX(30 * unit)
            .setStartDelay(0).setDuration(130).setInterpolator(DecelerateInterpolator()).withEndAction { view.visibility = View.GONE }.start()
    }

    private inner class Drag : View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f; private var startY = 0f; private var fromX = 0; private var fromY = 0; private var moved = false
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = event.rawX; startY = event.rawY; fromX = place.x; fromY = place.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX; val dy = event.rawY - startY
                    if (moved || hypot(dx, dy) > slop) {
                        moved = true
                        place.x = (fromX - dx).toInt().coerceAtLeast(0); place.y = (fromY - dy).toInt().coerceAtLeast(0)
                        strip?.let { runCatching { windows.updateViewLayout(it, place) } }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) view.performClick()
            }
            return true
        }
    }

    private enum class Kind { Light, Mic, Open, End }

    private inner class Light(private val kind: Kind) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2 * unit; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
        private var glow = 0f
        private val box = RectF()
        private val stops = floatArrayOf(0f, .5f, 1f)
        private val live = intArrayOf(0xFF7FB4FF.toInt(), 0xAA2E6BFF.toInt(), 0)
        private val silent = intArrayOf(0xFF5B6472.toInt(), 0x445B6472, 0)

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f; val r = c - 2 * unit
            val muted = call()?.muted == true
            fill.shader = null
            fill.color = when { kind == Kind.End -> 0xFFE5484D.toInt(); kind == Kind.Mic && muted -> 0xFF4A5590.toInt(); else -> 0xFF0D0F14.toInt() }
            canvas.drawCircle(c, c, r, fill)
            if (kind == Kind.Light) {
                glow += ((if (muted) 0f else level()).coerceIn(0f, 1f) - glow) * .25f
                val reach = r * (1.05f + .55f * glow)
                fill.shader = RadialGradient(c, height + r * (.25f - .5f * glow), reach * 1.25f,
                    if (muted) silent else live, stops, Shader.TileMode.CLAMP)
                canvas.drawCircle(c, c, r, fill)
                if (muted) mic(canvas, c, true)
                if (abs(glow) > .002f || !muted) postInvalidateDelayed(33)
            } else when (kind) {
                Kind.Mic -> mic(canvas, c, muted)
                Kind.End -> { val s = 7 * unit; canvas.drawLine(c - s, c - s, c + s, c + s, line); canvas.drawLine(c + s, c - s, c - s, c + s, line) }
                else -> {
                    val s = 8 * unit
                    canvas.drawLine(c - s, c + s, c + s, c - s, line)
                    canvas.drawLine(c - s * .3f, c - s, c + s, c - s, line); canvas.drawLine(c + s, c - s, c + s, c + s * .3f, line)
                }
            }
        }

        private fun mic(canvas: Canvas, c: Float, off: Boolean) {
            val u = unit
            box.set(c - 3.5f * u, c - 9 * u, c + 3.5f * u, c + 2 * u)
            canvas.drawRoundRect(box, 3.5f * u, 3.5f * u, line)
            box.set(c - 7 * u, c - 8 * u, c + 7 * u, c + 6 * u)
            canvas.drawArc(box, 10f, 160f, false, line)
            canvas.drawLine(c, c + 6 * u, c, c + 9 * u, line)
            if (off) canvas.drawLine(c - 9 * u, c - 9 * u, c + 9 * u, c + 9 * u, line)
        }
    }

    companion object {
        fun allowed(context: Context) = Settings.canDrawOverlays(context)
        fun request(context: Context) = runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
        }
    }
}
