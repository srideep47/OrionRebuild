package com.legion.orion.terminal

import java.io.Closeable
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal object PtyNative {
    init { System.loadLibrary("orion_pty") }
    external fun spawn(args: Array<String>, env: Array<String>, directory: String, command: Boolean): Long
    external fun read(fd: Int, wakeFd: Int, wantWrite: Boolean, buffer: ByteArray): Int
    external fun write(fd: Int, input: ByteArray, offset: Int): Int
    external fun resize(fd: Int, rows: Int, columns: Int)
    external fun createWake(): Int
    external fun wake(fd: Int)
    external fun closeDescriptors(fd: Int, wakeFd: Int)
    external fun reap(pid: Int, terminate: Boolean): Int
}

class TerminalSession private constructor(
    argv: List<String>,
    env: Map<String, String>,
    workingDirectory: File,
    private val command: Boolean,
    private val record: (ByteArray) -> Unit,
) : Closeable {
    constructor(argv: List<String>, env: Map<String, String>, workingDirectory: File,
                record: (ByteArray) -> Unit = {}) : this(argv, env, workingDirectory, false, record)

    companion object {
        /** Same cancellation and reaping as a terminal, with byte-exact merged output and EOF on stdin. */
        fun command(argv: List<String>, env: Map<String, String>, workingDirectory: File,
                    record: (ByteArray) -> Unit) = TerminalSession(argv, env, workingDirectory, true, record)
    }

    private val closeRequested = AtomicBoolean()
    private var wakeFd = PtyNative.createWake()
    private val input = ArrayBlockingQueue<ByteArray>(128)
    private val size = AtomicReference<Pair<Int, Int>?>()
    private val history = ArrayDeque<ByteArray>()
    private var historySize = 0
    private var outputEnd = 0L
    private val display = lazy { NativeTerminalDisplay(this) }
    internal val nativeDisplay: NativeTerminalDisplay get() = display.value
    private var output: ((ByteArray) -> Unit)? = null
    private val termination = CompletableFuture<Int>()

    fun onExit(listener: (Int) -> Unit) {
        termination.thenAccept(listener)
    }

    @Volatile
    var exitCode: Int? = null
        private set
    val isRunning: Boolean get() = exitCode == null

    init {
        // Linux binds the parent-death signal to the thread that forked. The pump stays alive
        // until this child exits, whereas a pooled coroutine worker can retire while it runs.
        val started = CompletableFuture<Unit>()
        thread(name = "orion-pty", isDaemon = true) {
            val handle = try {
                val args = argv.toTypedArray()
                val variables = env.map { (key, value) -> "$key=$value" }.toTypedArray()
                PtyNative.spawn(args, variables, workingDirectory.absolutePath, command)
            } catch (failure: Throwable) {
                PtyNative.closeDescriptors(-1, wakeFd)
                started.completeExceptionally(failure)
                return@thread
            }
            started.complete(Unit)
            pump(handle)
        }
        try { started.join() } catch (failure: CompletionException) { throw failure.cause ?: failure }
    }

    @Synchronized
    fun attach(listener: (ByteArray) -> Unit): ByteArray {
        output = listener
        val snapshot = ByteArray(historySize)
        var offset = 0
        for (part in history) {
            part.copyInto(snapshot, offset)
            offset += part.size
        }
        return snapshot
    }

    @Synchronized
    fun detach(listener: (ByteArray) -> Unit) {
        if (output === listener) output = null
    }

    internal class OutputSlice(val bytes: ByteArray, val end: Long, val replay: Boolean)

    @Synchronized
    internal fun outputSince(position: Long): OutputSlice {
        val start = outputEnd - historySize
        val replay = position !in start..outputEnd
        val result = ByteArray((outputEnd - if (replay) start else position).toInt())
        // Work backwards so a short live write doesn't scan the scrollback.
        var remaining = result.size
        val parts = history.descendingIterator()
        while (remaining > 0) {
            val bytes = parts.next()
            val count = minOf(remaining, bytes.size)
            bytes.copyInto(result, remaining - count, bytes.size - count)
            remaining -= count
        }
        return OutputSlice(result, outputEnd, replay)
    }

    @Synchronized
    private fun publish(part: ByteArray) {
        history.addLast(part)
        historySize += part.size
        outputEnd += part.size
        while (historySize > 256 * 1024) historySize -= history.removeFirst().size
        record(part)
        output?.invoke(part)
        if (display.isInitialized()) display.value.scheduleUpdate()
    }

    fun send(text: String) {
        enqueue(text.toByteArray(Charsets.UTF_8))
    }

    internal fun sendBytes(source: ByteArray, start: Int, count: Int) {
        // Terminal protocols can contain non-UTF-8 bytes, and the emulator reuses its input buffer.
        if (count in 1..128 * 1024) enqueue(source.copyOfRange(start, start + count))
    }

    @Synchronized
    private fun enqueue(bytes: ByteArray) {
        if (isRunning && bytes.size <= 128 * 1024 && input.offer(bytes)) PtyNative.wake(wakeFd)
    }

    @Synchronized
    fun resize(rows: Int, columns: Int) {
        size.set(rows.coerceIn(2, 1000) to columns.coerceIn(2, 1000))
        PtyNative.wake(wakeFd)
    }

    private fun pump(handle: Long) {
        val fd = handle.toInt()
        val pid = (handle ushr 32).toInt()
        val wake = wakeFd
        val buffer = ByteArray(16 * 1024)
        var pending: ByteArray? = null
        var offset = 0
        try {
            while (!closeRequested.get()) {
                size.getAndSet(null)?.let { (rows, columns) -> PtyNative.resize(fd, rows, columns) }
                if (pending == null) {
                    pending = input.poll()
                    offset = 0
                }
                pending?.let {
                    val count = PtyNative.write(fd, it, offset)
                    if (count < 0) return
                    offset += count
                    if (offset == it.size) pending = null
                }
                val count = PtyNative.read(fd, wake, pending != null || input.isNotEmpty(), buffer)
                if (count < 0) break
                if (count > 0) {
                    if (command) record(buffer.copyOf(count)) else publish(buffer.copyOf(count))
                }
            }
        } finally {
            synchronized(this) {
                wakeFd = -1
            }
            PtyNative.closeDescriptors(fd, wake)
            // A command can close its terminal streams and continue running. Keep Stop available until it exits.
            var exit = PtyNative.reap(pid, closeRequested.get())
            while (exit == -2) {
                Thread.sleep(35)
                exit = PtyNative.reap(pid, closeRequested.get())
            }
            try {
                if (!command) publish("\r\n[Process exited with status $exit]\r\n".toByteArray())
            } finally {
                exitCode = exit
                termination.complete(exit)
            }
        }
    }

    @Synchronized
    fun outputSequence(): Long = outputEnd

    /**
     * Returns up to [maxLines] recent non-blank lines stripped of ANSI escape sequences for
     * lightweight live window previews without attaching a full [TerminalView].
     */
    @Synchronized
    fun liveScreenLines(maxLines: Int = 8): List<String> {
        if (history.isEmpty() || maxLines <= 0) return emptyList()
        val tailCap = 4096
        val collected = ArrayList<ByteArray>()
        var bytesCount = 0
        val it = history.descendingIterator()
        while (it.hasNext() && bytesCount < tailCap) {
            val chunk = it.next()
            collected.add(chunk)
            bytesCount += chunk.size
        }
        val raw = ByteArray(bytesCount)
        var offset = 0
        for (i in collected.lastIndex downTo 0) {
            val chunk = collected[i]
            chunk.copyInto(raw, offset)
            offset += chunk.size
        }
        val text = stripAnsiEscapes(String(raw, Charsets.UTF_8))
        return text.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .toList()
            .takeLast(maxLines)
    }

    private fun stripAnsiEscapes(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (c == '\u001B') {
                i++
                if (i < n && input[i] == '[') {
                    i++
                    while (i < n && input[i] !in '@'..'~') i++
                    if (i < n) i++
                } else if (i < n && input[i] == ']') {
                    i++
                    while (i < n && input[i] != '\u0007' && !(input[i] == '\u001B' && i + 1 < n && input[i + 1] == '\\')) i++
                    if (i < n && input[i] == '\u0007') i++
                    else if (i + 1 < n) i += 2
                } else if (i < n) {
                    i++
                }
            } else if (c == '\r') {
                i++
            } else if (c == '\n' || c >= ' ') {
                sb.append(c)
                i++
            } else {
                i++
            }
        }
        return sb.toString()
    }

    @Synchronized
    override fun close() {
        closeRequested.set(true)
        PtyNative.wake(wakeFd)
    }
}
