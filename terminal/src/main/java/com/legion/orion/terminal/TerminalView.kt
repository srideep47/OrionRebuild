package com.legion.orion.terminal

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayOutputStream

@SuppressLint("SetJavaScriptEnabled")
class TerminalView(
    context: Context,
    session: TerminalSession,
    private var viewportLine: Int = -1,
    private val onRendererGone: (TerminalView) -> Unit,
    private val onViewportChanged: (Int) -> Unit = {},
) : WebView(context) {
    @Volatile private var session = session
    private val main = Handler(Looper.getMainLooper())
    private val pending = ByteArrayOutputStream()
    private var flushScheduled = false
    private var overflow = false
    @Volatile private var released = false
    private var rendererGone = false
    private var ready = false
    private var listening = false
    private var generation = 0
    private var nextBatch = 0
    private var inFlight: Int? = null
    private val receive: (ByteArray) -> Unit = { bytes ->
        synchronized(pending) {
            if (!overflow) {
                if (bytes.size > MAX_PENDING - pending.size()) {
                    pending.reset()
                    overflow = true
                } else pending.write(bytes)
            }
            if (!flushScheduled) {
                flushScheduled = true
                main.post(::flush)
            }
        }
    }

    init {
        setBackgroundColor(0xff1c1c1e.toInt())
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            setWebContentsDebuggingEnabled(true)
        }
        settings.javaScriptEnabled = true
        settings.allowContentAccess = false
        settings.allowFileAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val uri = request.url
                val file = uri.lastPathSegment
                val type = when (file?.substringAfterLast('.')) {
                    "html" -> "text/html"
                    "css" -> "text/css"
                    "js" -> "text/javascript"
                    else -> null
                }
                if (uri.scheme == "https" && uri.host == "orion.local" && uri.path == "/terminal/$file" &&
                    type != null && file in trustedAssets
                ) {
                    return WebResourceResponse(type, "UTF-8", context.assets.open("terminal/$file"))
                }
                return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) Log.e("OrionTerminal", "Terminal page could not load: ${error.errorCode}")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!released) {
                    rendererGone = true
                    ready = false
                    (parent as? ViewGroup)?.removeView(this@TerminalView)
                    release()
                    onRendererGone(this@TerminalView)
                }
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.e("OrionTerminal", message.message())
                }
                return true
            }
        }
        addJavascriptInterface(Bridge(), "OrionPty")
        loadUrl("https://orion.local/terminal/index.html")
    }

    private fun flush() {
        if (!listening || inFlight != null) return
        val bytes = synchronized(pending) {
            flushScheduled = false
            if (overflow) null else pending.toByteArray().also { pending.reset() }
        }
        if (bytes == null) {
            // Chrome fell behind. Atomically collect the most recent bounded history from the PTY.
            replay()
        } else if (bytes.isNotEmpty()) {
            val batch = ++nextBatch
            inFlight = batch
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            evaluateJavascript("window.orionWrite('$encoded', $batch)", null)
        }
    }

    fun bind(next: TerminalSession) {
        if (session === next || released) return
        suspendOutput()
        session = next
        viewportLine = -1
        onViewportChanged(-1)
        resumeIfVisible()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Android may invoke this from the WebView superclass constructor.
        if (!ready) return
        if (visibility == View.VISIBLE) resumeIfVisible() else suspendOutput()
    }

    /**
     * Shell input must reach the PTY exactly as typed. Report a field with no suggestions and no
     * auto-capitalisation so keyboards such as SwiftKey and Gboard do not rewrite commands.
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs)
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ready) resumeIfVisible()
    }

    override fun onDetachedFromWindow() {
        if (ready) suspendOutput()
        super.onDetachedFromWindow()
    }

    private fun resumeIfVisible() {
        if (ready && !released && !listening && isAttachedToWindow && windowVisibility == View.VISIBLE) replay()
    }

    private fun suspendOutput() {
        if (listening) session.detach(receive)
        listening = false
        inFlight = null
        synchronized(pending) {
            pending.reset()
            overflow = false
            flushScheduled = false
        }
    }

    private fun replay() {
        suspendOutput()
        listening = true
        val reset = generation > 0
        generation++
        val batch = ++nextBatch
        inFlight = batch
        val history = Base64.encodeToString(session.attach(receive), Base64.NO_WRAP)
        evaluateJavascript("window.orionReplay('$history', $reset, $viewportLine, $generation, $batch)", null)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun rendered(batch: Int) {
            main.post {
                if (listening && inFlight == batch) {
                    inFlight = null
                    flush()
                }
            }
        }

        @JavascriptInterface
        fun viewport(line: Int, sourceGeneration: Int) {
            main.post {
                if (listening && generation == sourceGeneration && line != viewportLine) {
                    viewportLine = line
                    onViewportChanged(line)
                }
            }
        }

        @JavascriptInterface
        fun ready() = main.post {
            if (!released && !ready) {
                ready = true
                resumeIfVisible()
            }
        }.let { Unit }

        @JavascriptInterface
        fun send(text: String) {
            if (released) return
            val filter = inputFilter
            // The filter reads UI state (sticky Ctrl and Alt), so it runs on the main thread in typing order.
            if (filter == null) session.send(text) else main.post { if (!released) session.send(filter(text)) }
        }

        @JavascriptInterface
        fun resize(rows: Int, columns: Int) { if (!released) session.resize(rows, columns) }

        @JavascriptInterface
        fun openLink(url: String) {
            if (url.length > 4096) return
            val uri = Uri.parse(url)
            // HTTPS anywhere, or plain HTTP to this phone's own loopback, where CLI sign-in callbacks listen.
            val loopback = uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1")
            if ((uri.scheme != "https" && !loopback) || uri.host.isNullOrBlank() || uri.userInfo != null) return
            main.post {
                if (!released) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { Log.w("OrionTerminal", "Could not open the browser") }
                }
            }
        }
    }

    /** Rewrites typed input before it reaches the shell, for example to apply a sticky Ctrl from the key bar. */
    @Volatile var inputFilter: ((String) -> String)? = null

    fun release() {
        if (released) return
        released = true
        ready = false
        suspendOutput()
        main.removeCallbacksAndMessages(null)
        if (!rendererGone) removeJavascriptInterface("OrionPty")
        destroy()
    }

    fun pasteClipboard() {
        if (!ready || released) return
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
        val bytes = text.toByteArray()
        if (bytes.size > 128 * 1024) return
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        evaluateJavascript("window.orionPaste('$encoded')", null)
    }

    private companion object {
        const val MAX_PENDING = 64 * 1024
        val trustedAssets = setOf(
            "index.html", "xterm.css", "terminal.css", "xterm.js", "addon-fit.js", "addon-web-links.js", "terminal.js",
        )
    }
}
