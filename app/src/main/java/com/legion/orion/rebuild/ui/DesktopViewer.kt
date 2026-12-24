package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import com.legion.orion.rebuild.ui.theme.OrionActivitySpinner
import com.legion.orion.rebuild.ui.theme.KeyRow
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionContextMenu
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionKeyModifiers
import com.legion.orion.rebuild.ui.theme.OrionKeyStroke
import com.legion.orion.rebuild.ui.theme.OrionMenuAction
import com.legion.orion.rebuild.ui.theme.OrionType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.hypot

@Composable
internal fun DesktopViewer(
    socket: File,
    modifier: Modifier = Modifier,
    name: String = "Ubuntu desktop",
    resizeToView: Boolean = false,
) = key(socket, resizeToView) {
    var display by remember { mutableStateOf<DesktopFramebufferView?>(null) }
    var status by remember { mutableStateOf<String?>("Waiting for $name") }
    val renderVisible = LocalWindowRenderVisible.current
    var rightNext by remember { mutableStateOf(false) }
    var threeD by remember { mutableStateOf(usesThreeD(name)) }
    var zoomed by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(false) }
    val modifiers = remember { OrionKeyModifiers() }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { context ->
                    DesktopFramebufferView(context, socket, name, resizeToView, modifiers, { status = it },
                        { rightNext = false }, { zoomed = it }).also { display = it }
                },
                update = {
                    it.setRenderVisible(renderVisible)
                    it.setTouch(threeD, rightNext)
                },
                modifier = Modifier.fillMaxSize(),
            )
            status?.let { message ->
                Column(
                    Modifier.align(Alignment.Center).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OrionActivitySpinner(size = 24.dp, color = OrionColors.accentText)
                    Text(message)
                }
            }
        }
        val ready = status == null
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarIcon(OrionIcons.Keyboard, if (keys) "Hide keyboard" else "Keyboard", enabled = ready) {
                keys = !keys
                display?.showKeyboard(keys)
            }
            Text(when {
                rightNext -> "Tap to right-click"
                threeD -> "Two fingers orbit. Pinch to zoom."
                else -> "Hold to right-click. Two fingers scroll."
            }, Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = OrionType.secondary.copy(fontSize = 12.5.sp),
                color = if (rightNext) OrionColors.accentText else OrionColors.secondaryLabel)
            Box {
                var menu by remember { mutableStateOf(false) }
                BarIcon(OrionIcons.More, "Desktop options", enabled = ready) { menu = true }
                if (menu) OrionContextMenu(buildList {
                    add(OrionMenuAction("Right-click next tap", { rightNext = !rightNext }, OrionIcons.Pointer, checked = rightNext))
                    add(OrionMenuAction("3D controls", { threeD = !threeD }, OrionIcons.Cube, checked = threeD))
                    if (zoomed) add(OrionMenuAction("Fit to window", { display?.fit() }, OrionIcons.Monitor))
                }, { menu = false })
            }
        }
        if (keys && ready) KeyRow(modifiers) { display?.press(it) }
    }
}

/** Apps where two fingers should turn the model instead of scrolling. */
internal fun usesThreeD(name: String) =
    Regex("(?i)\\b(blender|freecad|godot|meshlab|openscad|wings ?3d|sweet home|prusa|cura)").containsMatchIn(name)

@SuppressLint("ViewConstructor") // AndroidView supplies the socket and callbacks.
private class DesktopFramebufferView(
    context: Context,
    path: File,
    name: String,
    private val resizeToView: Boolean,
    private val modifiers: OrionKeyModifiers,
    private val onStatus: (String?) -> Unit,
    private val onPointerModeUsed: () -> Unit,
    private val onZoomed: (Boolean) -> Unit,
) : View(context) {
    private val path = path.canonicalFile.also {
        require(it.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
    }
    private val viewport = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pressedKeys = mutableMapOf<Int, Int>()
    private var client: RfbConnection? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var pointerX = 0
    private var pointerY = 0
    private var buttons = 0
    private var lastMove = 0L
    private val syncDesktopSize = Runnable { client?.viewportChanged(width, height) }
    private var renderVisible = false
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private val density = resources.displayMetrics.density
    private val touch = DesktopTouch(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), 18 * density, object : DesktopTouch.Output {
        override fun mouse(x: Float, y: Float, buttons: Int) = send(x, y, buttons)
        override fun wheel(x: Float, y: Float, up: Boolean) {
            locatePointer(x, y)
            scroll(if (up) 8 else 16)
        }
        override fun zoom(factor: Float, x: Float, y: Float) = zoomAt(factor, x, y)
        override fun pan(dx: Float, dy: Float) = panBy(dx, dy)
        override val zoomed get() = zoom > 1f
    })
    private val hold = Runnable { if (touch.hold()) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        tag = com.legion.orion.rebuild.ui.shell.RightClick.OWNS_MOUSE
        contentDescription = "$name display"
        setBackgroundColor(android.graphics.Color.BLACK)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lateinit var connection: RfbConnection
        connection = RfbConnection(
            path,
            { value -> post { if (client === connection) onStatus(value) } },
            ::postInvalidateOnAnimation,
            resizeToView,
        )
        client = connection
        setRenderVisible(renderVisible)
        connection.start()
    }

    fun setRenderVisible(visible: Boolean) {
        renderVisible = visible
        client?.setVisible(visible && windowVisibility == VISIBLE)
        if (visible && windowVisibility == VISIBLE) client?.viewportChanged(width, height)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        setRenderVisible(renderVisible)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (resizeToView) {
            removeCallbacks(syncDesktopSize)
            postDelayed(syncDesktopSize, 150)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(syncDesktopSize)
        removeCallbacks(hold)
        touch.cancel()
        client?.close()
        client = null
        pressedKeys.clear()
        buttons = 0
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        viewport.setEmpty()
        client?.draw { frame ->
            frameWidth = frame.width
            frameHeight = frame.height
            val scale = minOf(width.toFloat() / frameWidth, height.toFloat() / frameHeight) * zoom
            // Zoomed in, the picture can move until its edge meets the edge of the window.
            val roomX = maxOf(0f, (frameWidth * scale - width) / 2f)
            val roomY = maxOf(0f, (frameHeight * scale - height) / 2f)
            panX = panX.coerceIn(-roomX, roomX)
            panY = panY.coerceIn(-roomY, roomY)
            val left = (width - frameWidth * scale) / 2f + panX
            val top = (height - frameHeight * scale) / 2f + panY
            viewport.set(left, top, left + frameWidth * scale, top + frameHeight * scale)
            canvas.drawBitmap(frame, null, viewport, paint)
        }
    }

    fun setTouch(threeD: Boolean, rightNext: Boolean) {
        touch.threeD = threeD
        touch.nextButton = if (rightNext) 4 else 0
    }

    fun fit() {
        zoom = 1f
        panX = 0f
        panY = 0f
        onZoomed(false)
        invalidate()
    }

    private fun zoomAt(factor: Float, x: Float, y: Float) {
        val next = (zoom * factor).coerceIn(1f, 5f)
        val change = next / zoom
        // Keep the point between the fingers in place.
        panX = (panX + width / 2f - x) * change + x - width / 2f
        panY = (panY + height / 2f - y) * change + y - height / 2f
        if ((next > 1f) != (zoom > 1f)) onZoomed(next > 1f)
        zoom = next
        invalidate()
    }

    private fun panBy(dx: Float, dy: Float) {
        panX += dx
        panY += dy
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (viewport.isEmpty) return false
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) return onMouse(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!viewport.contains(event.x, event.y)) return false
                requestFocus()
                touch.down(event.x, event.y)
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(hold)
                touch.second(middleX(event), middleY(event), span(event))
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) touch.moveTwo(middleX(event), middleY(event), span(event))
                else touch.move(event.x, event.y)
                if (!touch.waiting) removeCallbacks(hold)
            }
            MotionEvent.ACTION_POINTER_UP -> touch.oneLeft()
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                val armed = touch.nextButton != 0
                touch.up(event.x, event.y)
                if (armed && touch.nextButton == 0) onPointerModeUsed()
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                touch.cancel()
            }
        }
        return true
    }

    private fun middleX(event: MotionEvent) = (event.getX(0) + event.getX(1)) / 2
    private fun middleY(event: MotionEvent) = (event.getY(0) + event.getY(1)) / 2
    private fun span(event: MotionEvent) = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    private fun onMouse(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!viewport.contains(event.x, event.y)) return false
                requestFocus()
                send(event.x, event.y, when {
                    event.buttonState and MotionEvent.BUTTON_SECONDARY != 0 -> 4
                    event.buttonState and MotionEvent.BUTTON_TERTIARY != 0 -> 2
                    else -> 1
                })
            }
            MotionEvent.ACTION_MOVE -> send(event.x, event.y, buttons)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                send(event.x, event.y, 0)
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    /** Presses and releases always go out. Moves are limited to 50 a second. */
    private fun send(x: Float, y: Float, mask: Int) {
        locatePointer(x, y)
        val changed = mask != buttons
        buttons = mask
        val now = SystemClock.uptimeMillis()
        if (!changed && now - lastMove < 20) return
        lastMove = now
        client?.pointer(pointerX, pointerY, mask, important = changed)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!viewport.isEmpty && event.actionMasked == MotionEvent.ACTION_SCROLL) {
            locatePointer(event.x, event.y)
            val amount = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (amount != 0f) scroll(if (amount > 0) 8 else 16)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun locatePointer(x: Float, y: Float) {
        pointerX = ((x - viewport.left) / viewport.width() * frameWidth).toInt().coerceIn(0, frameWidth - 1)
        pointerY = ((y - viewport.top) / viewport.height() * frameHeight).toInt().coerceIn(0, frameHeight - 1)
    }

    fun scroll(button: Int) {
        if (viewport.isEmpty) return
        if (pointerX == 0 && pointerY == 0) {
            pointerX = frameWidth / 2
            pointerY = frameHeight / 2
        }
        client?.pointer(pointerX, pointerY, button)
        client?.pointer(pointerX, pointerY, 0)
    }

    fun showKeyboard(show: Boolean) {
        val keyboard = context.getSystemService(InputMethodManager::class.java) ?: return
        if (show) {
            requestFocus()
            keyboard.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        } else keyboard.hideSoftInputFromWindow(windowToken, 0)
    }

    /** A key from the row above the keyboard. */
    fun press(stroke: OrionKeyStroke) = withModifiers(stroke) {
        when (stroke.key) {
            "Escape" -> client?.stroke(0xff1b)
            "Tab" -> client?.stroke(0xff09)
            "ArrowLeft" -> client?.stroke(0xff51)
            "ArrowUp" -> client?.stroke(0xff52)
            "ArrowRight" -> client?.stroke(0xff53)
            "ArrowDown" -> client?.stroke(0xff54)
            else -> client?.text(stroke.key, false)
        }
    }

    private fun withModifiers(stroke: OrionKeyStroke, send: () -> Unit) {
        if (stroke.ctrl) client?.key(0xffe3, down = true)
        if (stroke.alt) client?.key(0xffe9, down = true)
        send()
        if (stroke.alt) client?.key(0xffe9, down = false)
        if (stroke.ctrl) client?.key(0xffe3, down = false)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): BaseInputConnection {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            private var composing = ""

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composing = ""
                sendText(text?.toString().orEmpty())
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composing = text?.toString().orEmpty()
                // A shortcut such as Ctrl+S must not wait for the keyboard to finish a word.
                if (composing.isNotEmpty() && (modifiers.ctrl || modifiers.alt)) {
                    sendText(composing)
                    composing = ""
                    context.getSystemService(InputMethodManager::class.java)?.restartInput(this@DesktopFramebufferView)
                }
                return true
            }

            override fun finishComposingText(): Boolean {
                if (composing.isNotEmpty()) sendText(composing)
                composing = ""
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val applied = beforeLength.coerceIn(0, composing.length)
                composing = composing.dropLast(applied)
                repeat((beforeLength - applied).coerceIn(0, 64)) { client?.stroke(0xff08) }
                repeat(afterLength.coerceIn(0, 64)) { client?.stroke(0xffff) }
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                finishComposingText()
                client?.stroke(0xff0d)
                return true
            }
        }
    }

    private fun sendText(text: String) {
        val hardwareShiftHeld = KeyEvent.KEYCODE_SHIFT_LEFT in pressedKeys || KeyEvent.KEYCODE_SHIFT_RIGHT in pressedKeys
        if (text.isEmpty()) return
        withModifiers(modifiers.consume(text)) { client?.text(text, hardwareShiftHeld) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val symbol = pressedKeys[keyCode] ?: event.keysym()
        if (symbol == 0) return super.onKeyDown(keyCode, event)
        pressedKeys[keyCode] = symbol
        client?.key(symbol, down = true)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val symbol = pressedKeys.remove(keyCode) ?: return super.onKeyUp(keyCode, event)
        client?.key(symbol, down = false)
        return true
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) {
            pressedKeys.values.forEach { client?.key(it, down = false) }
            pressedKeys.clear()
        }
    }
}

private class RfbConnection(
    private val path: File,
    private val status: (String?) -> Unit,
    private val invalidate: () -> Unit,
    resizeToView: Boolean,
) {
    private val frameLock = Any()
    private var frame: Bitmap? = null
    private var pixelBytes = ByteArray(0)
    private var pixelColors = IntArray(0)
    private val connectionLock = Any()
    private var socket: LocalSocket? = null
    @Volatile private var closed = false
    @Volatile private var outgoing: ArrayBlockingQueue<ByteArray>? = null
    private val desktopResize = if (resizeToView) RfbDesktopResize { send(it) } else null
    private val frames = RfbFrameDemand(::requestFrame)
    private val reader = thread(start = false, isDaemon = true, name = "orion-desktop-reader", block = ::connect)

    fun start() = reader.start()

    fun setVisible(visible: Boolean) {
        if (frames.setVisible(visible) && visible) invalidate()
    }

    fun viewportChanged(width: Int, height: Int) {
        if (frames.isVisible()) desktopResize?.viewportChanged(width, height)
    }

    fun close() {
        synchronized(connectionLock) { closed = true }
        frames.close()
        disconnect()
        reader.interrupt()
    }

    fun draw(draw: (Bitmap) -> Unit) = synchronized(frameLock) { frame?.let(draw) }

    private fun connect() {
        while (!closed) {
            try {
                if (!frames.awaitVisibility()) return
            } catch (_: InterruptedException) {
                return
            }
            val connection = LocalSocket()
            synchronized(connectionLock) {
                if (closed) {
                    connection.close()
                    return
                }
                socket = connection
            }
            var writer: Thread? = null
            var established = false
            try {
                connection.connect(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM))
                connection.soTimeout = 5_000
                val input = DataInputStream(BufferedInputStream(connection.inputStream, 65_536))
                val output = DataOutputStream(connection.outputStream)
                handshake(input, output)
                established = true
                connection.soTimeout = 0
                val pending = ArrayBlockingQueue<ByteArray>(128)
                outgoing = pending
                writer = thread(isDaemon = true, name = "orion-desktop-writer") {
                    try {
                        while (!closed) output.write(pending.take())
                    } catch (_: InterruptedException) {
                        // Closing the desktop stops the writer even if its queue is empty.
                    } catch (_: IOException) {
                        closeSocket(connection)
                    }
                }
                frames.setConnected(true)
                readFrames(input)
            } catch (error: IOException) {
                if (!closed) {
                    status(error.message?.takeIf { it.startsWith("Display") }
                        ?: if (established) "Reconnecting to Ubuntu desktop" else "Waiting for Ubuntu desktop")
                }
            } finally {
                frames.setConnected(false)
                outgoing = null
                desktopResize?.disconnected()
                writer?.interrupt()
                closeSocket(connection)
                synchronized(connectionLock) { if (socket === connection) socket = null }
                synchronized(frameLock) { frame = null }
                invalidate()
            }
            try {
                Thread.sleep(750)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun handshake(input: DataInputStream, output: DataOutputStream) {
        val protocol = ByteArray(12).also(input::readFully)
        if (!protocol.contentEquals(RFB_VERSION)) throw IOException("Display requires RFB 3.8")
        output.write(RFB_VERSION)
        val choices = ByteArray(input.readUnsignedByte()).also(input::readFully)
        if (1.toByte() !in choices) throw IOException("Display did not offer local authentication mode")
        output.writeByte(1)
        if (input.readInt() != 0) throw IOException("Display connection was rejected")
        output.writeByte(1)
        resize(input.readUnsignedShort(), input.readUnsignedShort())
        input.discard(16)
        skipText(input)
        output.write(message {
            writeInt(0) // SetPixelFormat, followed by a 32-bit little-endian RGB pixel format.
            writeByte(32)
            writeByte(24)
            writeByte(0)
            writeByte(1)
            repeat(3) { writeShort(255) }
            writeByte(16)
            writeByte(8)
            writeByte(0)
            repeat(3) { writeByte(0) }
            writeByte(2) // SetEncodings.
            writeByte(0)
            writeShort(if (desktopResize != null) 3 else 2)
            writeInt(0) // Raw pixel rectangles.
            if (desktopResize != null) writeInt(-308) // ExtendedDesktopSize and client resize requests.
            writeInt(-223) // DesktopSize resize notifications.
        })
    }

    private fun readFrames(input: DataInputStream) {
        var displayed = false
        while (!closed) {
            when (input.readUnsignedByte()) {
                0 -> {
                    input.readUnsignedByte()
                    val rectangles = input.readUnsignedShort()
                    if (rectangles > 4096) throw IOException("Display update exceeds the rectangle limit")
                    val paintUpdate = frames.isVisible()
                    var resized = false
                    var pixelsReceived = false
                    repeat(rectangles) {
                        val x = input.readUnsignedShort()
                        val y = input.readUnsignedShort()
                        val w = input.readUnsignedShort()
                        val h = input.readUnsignedShort()
                        when (input.readInt()) {
                            0 -> {
                                readRectangle(input, x, y, w, h, paintUpdate)
                                pixelsReceived = true
                            }
                            -223 -> resized = resize(w, h) || resized
                            -308 -> resized = readDesktopLayout(input, x, y, w, h) || resized
                            else -> throw IOException("Display sent an unsupported encoding")
                        }
                    }
                    if (paintUpdate) {
                        invalidate()
                        if (!displayed && pixelsReceived) {
                            status(null)
                            displayed = true
                        }
                    }
                    frames.received(refresh = resized || !paintUpdate && pixelsReceived)
                }
                2 -> Unit // Bell.
                3 -> {
                    input.discard(3)
                    skipText(input)
                }
                else -> throw IOException("Display sent an unsupported message")
            }
        }
    }

    private fun readDesktopLayout(input: DataInputStream, reason: Int, result: Int, width: Int, height: Int): Boolean {
        val screens = input.readUnsignedByte()
        input.discard(3)
        val screen = if (screens == 1) {
            val id = input.readInt()
            input.discard(8) // Screen origin and dimensions.
            RfbScreen(id, input.readInt())
        } else {
            input.discard(screens * 16)
            null
        }
        val reply = reason == 1
        val accepted = !reply || result == 0
        val resized = accepted && resize(width, height)
        desktopResize?.layoutReceived(DesktopResolution(width, height), screen, reply, accepted)
        return resized
    }

    private fun resize(width: Int, height: Int): Boolean {
        if (!DesktopResolution(width, height).supported) {
            throw IOException("Display resolution exceeds the viewer limit")
        }
        return synchronized(frameLock) {
            if (frame?.width == width && frame?.height == height) return@synchronized false
            frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            true
        }
    }

    private fun readRectangle(input: DataInputStream, x: Int, y: Int, width: Int, height: Int, paintUpdate: Boolean) {
        val bitmap = frame ?: throw IOException("Display has no framebuffer")
        if (width < 1 || height < 1 || x + width > bitmap.width || y + height > bitmap.height) {
            throw IOException("Display rectangle is outside the framebuffer")
        }
        if (!paintUpdate) {
            input.discard(width * height * 4)
            return
        }
        val rows = minOf(height, 32)
        if (pixelColors.size < width * rows) {
            pixelColors = IntArray(width * rows)
            pixelBytes = ByteArray(width * rows * 4)
        }
        var row = 0
        while (row < height) {
            val count = minOf(rows, height - row)
            input.readFully(pixelBytes, 0, width * count * 4)
            for (index in 0 until width * count) {
                val offset = index * 4
                val red = pixelBytes[offset + 2].toInt() and 255
                val green = pixelBytes[offset + 1].toInt() and 255
                val blue = pixelBytes[offset].toInt() and 255
                pixelColors[index] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
            synchronized(frameLock) { bitmap.setPixels(pixelColors, 0, width, x, y + row, width, count) }
            row += count
        }
    }

    private fun requestFrame(incremental: Boolean) {
        val resolution = synchronized(frameLock) { frame?.let { DesktopResolution(it.width, it.height) } } ?: return
        send(message {
            writeByte(3)
            writeBoolean(incremental)
            writeShort(0)
            writeShort(0)
            writeShort(resolution.width)
            writeShort(resolution.height)
        })
    }

    fun pointer(x: Int, y: Int, buttons: Int, important: Boolean = true) = send(message {
        writeByte(5)
        writeByte(buttons)
        writeShort(x)
        writeShort(y)
    }, important)

    fun key(symbol: Int, down: Boolean) = send(message { writeKey(symbol, down) })

    fun stroke(symbol: Int) = send(message {
        writeKey(symbol, true)
        writeKey(symbol, false)
    })

    fun text(text: String, hardwareShiftHeld: Boolean) = send(message {
        var syntheticShift = false
        text.take(4096).codePoints().forEach { character ->
            val symbol = when (character) {
                9 -> 0xff09
                10, 13 -> 0xff0d
                else -> unicodeKeysym(character)
            }
            if (symbol != 0) {
                // QEMU maps these keysyms to the base US scancode. The guest needs the Shift key event too.
                val needsShift = character in 'A'.code..'Z'.code ||
                    (character <= 0x7f && character.toChar() in US_SHIFT_SYMBOLS)
                val nextShift = needsShift && !hardwareShiftHeld
                if (syntheticShift != nextShift) {
                    writeKey(LEFT_SHIFT, nextShift)
                    syntheticShift = nextShift
                }
                writeKey(symbol, true)
                writeKey(symbol, false)
            }
        }
        if (syntheticShift) writeKey(LEFT_SHIFT, false)
    })

    private fun send(bytes: ByteArray, important: Boolean = true) {
        val pending = outgoing ?: return
        // Reconnect rather than leave guest keys or buttons held if a release cannot be sent.
        if (!pending.offer(bytes) && important) synchronized(connectionLock) {
            if (outgoing === pending) socket?.let(::closeSocket)
        }
    }

    private fun disconnect() = synchronized(connectionLock) { socket?.let(::closeSocket) }

    private fun closeSocket(connection: LocalSocket) {
        runCatching { connection.shutdownInput() }
        runCatching { connection.shutdownOutput() }
        runCatching { connection.close() }
    }

    private fun skipText(input: DataInputStream) {
        val length = input.readInt()
        if (length !in 0..1_048_576) throw IOException("Display text exceeds the viewer limit")
        input.discard(length)
    }

    private companion object {
        val RFB_VERSION = "RFB 003.008\n".toByteArray(Charsets.US_ASCII)
    }
}

private fun DataInputStream.discard(length: Int) {
    var remaining = length
    while (remaining > 0) {
        val skipped = skipBytes(remaining)
        if (skipped == 0) {
            readByte()
            remaining--
        } else remaining -= skipped
    }
}

private fun message(write: DataOutputStream.() -> Unit): ByteArray =
    ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

private fun DataOutputStream.writeKey(symbol: Int, down: Boolean) {
    writeByte(4)
    writeBoolean(down)
    writeShort(0)
    writeInt(symbol)
}

private fun unicodeKeysym(code: Int): Int = when (code) {
    in 0x20..0x7e, in 0xa0..0xff -> code
    in 0x100..0xd7ff, in 0xe000..0x10ffff -> 0x01000000 or code
    else -> 0
}

private const val LEFT_SHIFT = 0xffe1
private const val US_SHIFT_SYMBOLS = "~!@#\$%^&*()_+{}|:\"<>?"

private fun KeyEvent.keysym(): Int = when (keyCode) {
    KeyEvent.KEYCODE_DEL -> 0xff08
    KeyEvent.KEYCODE_TAB -> 0xff09
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xff0d
    KeyEvent.KEYCODE_ESCAPE -> 0xff1b
    KeyEvent.KEYCODE_MOVE_HOME -> 0xff50
    KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
    KeyEvent.KEYCODE_DPAD_UP -> 0xff52
    KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
    KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
    KeyEvent.KEYCODE_PAGE_UP -> 0xff55
    KeyEvent.KEYCODE_PAGE_DOWN -> 0xff56
    KeyEvent.KEYCODE_MOVE_END -> 0xff57
    KeyEvent.KEYCODE_INSERT -> 0xff63
    KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
    KeyEvent.KEYCODE_SHIFT_LEFT -> LEFT_SHIFT
    KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xffe2
    KeyEvent.KEYCODE_CTRL_LEFT -> 0xffe3
    KeyEvent.KEYCODE_CTRL_RIGHT -> 0xffe4
    KeyEvent.KEYCODE_CAPS_LOCK -> 0xffe5
    KeyEvent.KEYCODE_META_LEFT -> 0xffeb
    KeyEvent.KEYCODE_META_RIGHT -> 0xffec
    KeyEvent.KEYCODE_ALT_LEFT -> 0xffe9
    KeyEvent.KEYCODE_ALT_RIGHT -> 0xffea
    in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0xffbe + keyCode - KeyEvent.KEYCODE_F1
    else -> unicodeKeysym(getUnicodeChar(metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK).inv()))
}
