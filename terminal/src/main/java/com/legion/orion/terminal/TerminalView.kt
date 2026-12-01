package com.legion.orion.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.net.Uri
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalSession as DisplaySession
import com.termux.view.TerminalView as CanvasTerminal
import com.termux.view.TerminalViewClient
import kotlin.math.roundToInt

/** The Android surface is disposable. The PTY and its emulator belong to the running job. */
class TerminalView(
    context: Context,
    private val orionSession: TerminalSession,
    initialViewportLine: Int = -1,
    private val onViewportChanged: (Int) -> Unit = {},
) : CanvasTerminal(context, null) {
    var stickyCtrl: () -> Boolean = { false }
    var stickyAlt: () -> Boolean = { false }
    var consumeSticky: () -> Unit = {}

    private val terminalDisplay get() = orionSession.nativeDisplay
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)
    private var attached = false
    private var released = false
    private var savedLine = initialViewportLine
    private var restoreLine = true
    private var fontSp = 13
    private var imeConnection: BaseInputConnection? = null

    private val listener = object : NativeTerminalDisplay.Listener {
        override fun screenChanged() {
            if (!attached) return
            val current = terminalDisplay.terminal.emulator
            if (width > 0 && height > 0 && mEmulator !== current) {
                mEmulator = current
                restoreLine = true
                setTerminalCursorBlinkerState(true, true)
            }
            onScreenUpdated()
            restoreViewport()
        }

        override fun openUri(uri: String) { if (attached) openLink(uri) }
        override fun copySelection(text: String) { if (attached) copyText(text) }
        override fun pasteRequested() { if (attached) pasteClipboard() }
    }

    init {
        setTerminalViewClient(Client())
        isFocusableInTouchMode = true
        isFocusable = true
        isVerticalScrollBarEnabled = true
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        contentDescription = "Terminal"
        applyFont()
        setTerminalCursorBlinkerRate(550)
    }

    private fun applyFont() {
        setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat(), resources.displayMetrics).roundToInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown && windowVisibility == View.VISIBLE) connect()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow) connect() else disconnect()
    }

    override fun onDetachedFromWindow() {
        imeConnection = null
        disconnect()
        super.onDetachedFromWindow()
    }

    private fun connect() {
        if (released || attached) return
        attached = true
        restoreLine = true
        attachSession(terminalDisplay.terminal)
        terminalDisplay.attach(listener)
        listener.screenChanged()
        setTerminalCursorBlinkerState(true, true)
    }

    private fun disconnect() {
        if (!attached) return
        saveViewport()
        attached = false
        terminalDisplay.detach(listener)
        setTerminalCursorBlinkerState(false, false)
    }

    fun release() {
        disconnect()
        released = true
        consumeSticky = {}
        stickyCtrl = { false }
        stickyAlt = { false }
    }

    override fun updateSize() {
        val lineBeforeResize = if (restoreLine) savedLine else viewportLine()
        super.updateSize()
        if (lineBeforeResize != null && lineBeforeResize >= 0) {
            savedLine = lineBeforeResize
            restoreLine = true
        }
        if (attached) restoreViewport()
    }

    private fun restoreViewport() {
        val screen = mEmulator?.screen ?: return
        if (!restoreLine) return
        topRow = if (savedLine < 0) 0 else (savedLine - screen.activeTranscriptRows).coerceIn(-screen.activeTranscriptRows, 0)
        restoreLine = false
        invalidate()
    }

    private fun viewportLine(): Int? {
        val screen = mEmulator?.screen ?: return null
        return if (topRow == 0) -1 else screen.activeTranscriptRows + topRow
    }

    private fun saveViewport() {
        if (restoreLine) return
        val line = viewportLine() ?: return
        if (line != savedLine) {
            savedLine = line
            onViewportChanged(line)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (attached) saveViewport()
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        imeConnection = connection as? BaseInputConnection
        // Each new connection has an empty editable. Give the IME the current cursor
        // immediately so it can discard composing and shift state from the previous field.
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        // SwiftKey on Android 9 still auto-shifts commands in URI and visible-password fields.
        // The terminal draws PTY output itself, so a password keyboard does not mask the terminal.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return connection
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed && event.isShiftPressed) {
            if (keyCode == KeyEvent.KEYCODE_V) { pasteClipboard(); return true }
            if (keyCode == KeyEvent.KEYCODE_C && isSelectingText) {
                copyText(selectedText.orEmpty())
                stopTextSelectionMode()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun handleKeyCode(keyCode: Int, keyMod: Int): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER && keyMod == 0) finishPendingComposition()
        val handled = super.handleKeyCode(keyCode, keyMod)
        if (handled) {
            consumeSticky()
            val scrolling = keyMod and KeyHandler.KEYMOD_SHIFT != 0 &&
                keyCode in listOf(KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN)
            if (!scrolling) topRow = 0
        }
        return handled
    }

    private fun finishPendingComposition() {
        val connection = imeConnection ?: return
        val editable = connection.editable ?: return
        if (BaseInputConnection.getComposingSpanStart(editable) < 0) return
        // The toolbar can submit a command while its last word is still owned by the IME.
        connection.finishComposingText()
        context.getSystemService(InputMethodManager::class.java).restartInput(this)
    }

    fun sendKey(key: String, ctrl: Boolean = false, alt: Boolean = false) {
        if (!attached || mEmulator == null) return
        val keyCode = when (key) {
            "Enter" -> KeyEvent.KEYCODE_ENTER
            "Escape" -> KeyEvent.KEYCODE_ESCAPE
            "Tab" -> KeyEvent.KEYCODE_TAB
            "ArrowUp" -> KeyEvent.KEYCODE_DPAD_UP
            "ArrowDown" -> KeyEvent.KEYCODE_DPAD_DOWN
            "ArrowLeft" -> KeyEvent.KEYCODE_DPAD_LEFT
            "ArrowRight" -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> null
        }
        if (keyCode == null) key.codePoints().forEach { inputCodePoint(it, ctrl, alt) }
        else handleKeyCode(keyCode, (if (ctrl) KeyHandler.KEYMOD_CTRL else 0) or (if (alt) KeyHandler.KEYMOD_ALT else 0))
    }

    fun pasteClipboard() {
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(context)?.let { mEmulator?.paste(it.toString()) }
    }

    fun showKeyboard() {
        if (requestFocus()) post {
            if (isAttachedToWindow && hasFocus()) {
                context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
            }
        }
    }

    private fun copyText(text: String) {
        if (text.isNotEmpty()) clipboard.setPrimaryClip(ClipData.newPlainText("Terminal selection", text))
    }

    private fun openLink(text: String): Boolean {
        if (text.length > 4096 || text.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return false
        val uri = Uri.parse(text)
        val loopback = uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1", "[::1]")
        if ((uri.scheme != "https" && !loopback) || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        val result = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (result.isFailure) Log.w("OrionTerminal", "Could not open the browser")
        return result.isSuccess
    }

    private fun linkAt(event: MotionEvent): String? {
        val emulator = mEmulator ?: return null
        val (column, row) = getColumnAndRow(event, true)
        val screen = emulator.screen
        if (row !in -screen.activeTranscriptRows until emulator.mRows || column !in 0 until emulator.mColumns) return null
        screen.getLinkAt(column, row)?.let { return it }
        if (screen.getSelectedText(column, row, column, row).isBlank()) return null
        // Reassemble a wrapped logical line so sign-in URLs can span the width of the phone.
        val maxRows = 4096 / emulator.mColumns + 1
        var first = row
        while (first > -screen.activeTranscriptRows && row - first < maxRows && screen.getLineWrap(first - 1)) first--
        var last = row
        while (last < emulator.mRows - 1 && last - row < maxRows && screen.getLineWrap(last)) last++
        val offset = screen.getSelectedText(0, first, column, row).lastIndex
        val line = screen.getSelectedText(0, first, emulator.mColumns - 1, last)
        return WEB_LINK.findAll(line).firstOrNull { offset in it.range }?.value?.trimEnd('.', ',', ')', ']')
    }

    private inner class Client : TerminalViewClient {
        override fun onSingleTapUp(event: MotionEvent) {
            if (mEmulator?.isMouseTrackingActive == true) return
            if (linkAt(event)?.let(::openLink) == true) return
            if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                showKeyboard()
            }
        }

        override fun onScale(scale: Float): Float {
            if (scale in 0.9f..1.1f) return scale
            fontSp = (fontSp + if (scale > 1f) 1 else -1).coerceIn(9, 28)
            applyFont()
            return 1f
        }
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: DisplaySession): Boolean {
            // Termux has already sampled the modifier bits for this code point.
            consumeSticky()
            topRow = 0
            return false
        }
        override fun readControlKey() = stickyCtrl()
        override fun readAltKey() = stickyAlt()
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = hasFocus()
        override fun onKeyDown(keyCode: Int, e: KeyEvent, session: DisplaySession) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent) = false
        override fun onLongPress(event: MotionEvent) = false
        override fun onEmulatorSet() { if (attached) setTerminalCursorBlinkerState(true, true) }
        override fun copyModeChanged(copyMode: Boolean) = Unit
        override fun logError(tag: String, message: String) { Log.e(tag, message) }
        override fun logWarn(tag: String, message: String) { Log.w(tag, message) }
        override fun logInfo(tag: String, message: String) = Unit
        override fun logDebug(tag: String, message: String) = Unit
        override fun logVerbose(tag: String, message: String) = Unit
        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String, e: Exception) { Log.e(tag, "Terminal error", e) }
    }

    private companion object {
        val WEB_LINK = Regex("""https?://[^\s\p{Cntrl}<>"']+""")
    }
}
