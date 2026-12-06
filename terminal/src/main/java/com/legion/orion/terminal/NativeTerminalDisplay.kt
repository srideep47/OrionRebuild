package com.legion.orion.terminal

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import com.termux.terminal.TerminalColors
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession as DisplaySession
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

/** Screen and scrollback belong to the PTY. Views subscribe only while visible. */
internal class NativeTerminalDisplay(private val pty: TerminalSession) {
    interface Listener {
        fun screenChanged()
        fun openUri(uri: String)
        fun copySelection(text: String)
        fun pasteRequested()
    }

    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicBoolean()
    private val listeners = linkedSetOf<Listener>()
    private val choreographer by lazy { Choreographer.getInstance() }
    private val frame = Choreographer.FrameCallback {
        framePending = false
        finishUpdate()
    }
    private val fallback = Runnable { finishUpdate() }
    private var framePending = false
    private var emulator: TerminalEmulator? = null
    private var offset = -1L
    private var parsingOutput = false
    private var replaying = false
    private var cellWidth = 0
    private var cellHeight = 0

    val terminal: DisplaySession = object : DisplaySession() {
        override fun getEmulator() = this@NativeTerminalDisplay.emulator

        override fun updateSize(columns: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
            cellWidth = cellWidthPixels
            cellHeight = cellHeightPixels
            val current = this@NativeTerminalDisplay.emulator
            if (current == null) {
                this@NativeTerminalDisplay.emulator = newEmulator(columns, rows)
            } else {
                current.resize(columns, rows, cellWidth, cellHeight)
            }
            if (pty.isRunning) pty.resize(rows, columns)
            drain()
        }

        override fun write(data: ByteArray, start: Int, count: Int) {
            if (!replaying) pty.sendBytes(data, start, count)
        }

        override fun onOpenUri(uri: String) {
            if (!replaying) listeners.lastOrNull()?.openUri(uri)
        }

        override fun onCopyTextToClipboard(text: String) {
            if (!parsingOutput) listeners.lastOrNull()?.copySelection(text)
        }

        override fun onPasteTextFromClipboard() {
            if (!parsingOutput) listeners.lastOrNull()?.pasteRequested()
        }

        override fun onColorsChanged() = Unit
        override fun onBell() = Unit
        override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
    }

    fun attach(listener: Listener) {
        // Consume output from the hidden interval before allowing a browser hand-off.
        drain()
        listeners.add(listener)
    }

    fun detach(listener: Listener) {
        listeners.remove(listener)
    }

    fun scheduleUpdate() {
        if (pending.compareAndSet(false, true)) main.post {
            if (listeners.isNotEmpty()) {
                framePending = true
                choreographer.postFrameCallback(frame)
            }
            // Parse even without vsync. Hidden programs can send terminal queries and wait for a reply.
            main.postDelayed(fallback, 32L)
        }
    }

    private fun finishUpdate() {
        if (framePending) {
            choreographer.removeFrameCallback(frame)
            framePending = false
        }
        main.removeCallbacks(fallback)
        pending.set(false)
        drain()
    }

    private fun drain() {
        var current = emulator ?: return
        val next = pty.outputSince(offset)
        if (next.bytes.isEmpty()) {
            offset = next.end
            return
        }
        if (next.replay && offset >= 0) {
            current = newEmulator(current.mColumns, current.mRows)
            emulator = current
        }
        offset = next.end
        replaying = next.replay
        parsingOutput = true
        try {
            current.append(next.bytes, next.bytes.size)
        } finally {
            parsingOutput = false
            replaying = false
        }
        listeners.toList().forEach { it.screenChanged() }
    }

    private fun newEmulator(columns: Int, rows: Int): TerminalEmulator {
        return TerminalEmulator(terminal, columns, rows, cellWidth, cellHeight, 2500, null)
    }

    companion object {
        init {
            val colors = listOf("1c1c1e", "ff453a", "30d158", "ffd60a", "0a84ff", "bf5af2", "64d2ff", "e5e5ea",
                "8e8e93", "ff6961", "4cd964", "ffe066", "64b5ff", "da8fff", "8fe0ff", "ffffff")
            TerminalColors.COLOR_SCHEME.updateWith(Properties().apply {
                setProperty("foreground", "#f2f2f7")
                setProperty("background", "#1c1c1e")
                setProperty("cursor", "#0a84ff")
                colors.forEachIndexed { i, color -> setProperty("color$i", "#$color") }
            })
        }
    }
}
