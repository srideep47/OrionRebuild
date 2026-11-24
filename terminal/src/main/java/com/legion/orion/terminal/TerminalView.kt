package com.legion.orion.terminal

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayOutputStream

@SuppressLint("SetJavaScriptEnabled")
class TerminalView(context: Context, session: TerminalSession) : WebView(context) {
    @Volatile private var session = session
    private val main = Handler(Looper.getMainLooper())
    private val pending = ByteArrayOutputStream()
    private var flushScheduled = false
    private var released = false
    private var ready = false
    private val receive: (ByteArray) -> Unit = { bytes ->
        synchronized(pending) {
            pending.write(bytes)
            if (!flushScheduled) {
                flushScheduled = true
                main.post(::flush)
            }
        }
    }

    init {
        setBackgroundColor(0xff10151d.toInt())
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
        val bytes = synchronized(pending) {
            flushScheduled = false
            pending.toByteArray().also { pending.reset() }
        }
        if (!released && bytes.isNotEmpty()) {
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            evaluateJavascript("window.orionWrite('$encoded')", null)
        }
    }

    fun bind(next: TerminalSession) {
        if (session === next || released) return
        if (ready) session.detach(receive)
        synchronized(pending) { pending.reset() }
        session = next
        if (ready) attach(reset = true)
    }

    private fun attach(reset: Boolean = false) {
        val history = Base64.encodeToString(session.attach(receive), Base64.NO_WRAP)
        evaluateJavascript("window.orionReplay('$history', $reset)", null)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun ready() = main.post {
            if (!released && !ready) {
                ready = true
                attach()
            }
        }.let { Unit }

        @JavascriptInterface
        fun send(text: String) { session.send(text) }

        @JavascriptInterface
        fun resize(rows: Int, columns: Int) { session.resize(rows, columns) }

        @JavascriptInterface
        fun openLink(url: String) {
            if (url.length > 4096) return
            val uri = Uri.parse(url)
            if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) return
            main.post {
                if (!released) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { Log.w("OrionTerminal", "Could not open the browser") }
                }
            }
        }
    }

    fun release() {
        released = true
        session.detach(receive)
        main.removeCallbacksAndMessages(null)
        removeJavascriptInterface("OrionPty")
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
        val trustedAssets = setOf(
            "index.html", "xterm.css", "terminal.css", "xterm.js", "addon-fit.js", "addon-web-links.js", "terminal.js",
        )
    }
}
