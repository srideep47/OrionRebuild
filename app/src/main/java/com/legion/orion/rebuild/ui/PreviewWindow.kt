package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*

/** Keep the current page, DOM and history attached to the window while switching tools. */
internal class PreviewPages {
    private val views = mutableMapOf<String, WebView>()
    private val failed = mutableStateMapOf<String, Boolean>()
    fun get(id: String, create: () -> WebView): WebView = views.getOrPut(id, create)
    fun needsReload(id: String) = failed[id] == true
    fun retry(id: String) { failed.remove(id) }

    fun rendererGone(id: String, view: WebView) {
        if (views[id] === view) {
            views.remove(id)
            failed[id] = true
        }
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    fun retain(ids: Set<String>) {
        (failed.keys - ids).forEach(failed::remove)
        (views.keys - ids).forEach { id ->
            views.remove(id)?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
                view.stopLoading()
                view.destroy()
            }
        }
    }
}

private fun allowedPage(uri: Uri): Boolean {
    val host = uri.host ?: return false
    return uri.userInfo == null && (uri.scheme == "https" ||
        uri.scheme == "http" && host in setOf("localhost", "127.0.0.1"))
}

private fun previewAddress(text: String): String? {
    val raw = text.trim()
    if (raw.isEmpty()) return null
    val value = if ("://" in raw) raw else if (raw.substringBefore(':') in setOf("localhost", "127.0.0.1")) "http://$raw" else "https://$raw"
    val uri = Uri.parse(value)
    return value.takeIf { allowedPage(uri) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PreviewWindow(window: ShellWindow, store: ShellStore, pages: PreviewPages) {
    var address by rememberSaveable { mutableStateOf(window.ui["url"].orEmpty()) }
    var url by rememberSaveable { mutableStateOf(window.ui["url"].orEmpty()) }
    var error by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    val navigate = {
        val dest = previewAddress(address)
        error = dest == null
        if (dest != null) {
            url = dest
            store.windows.saveUi(window.id, mapOf("url" to dest))
            if (pages.needsReload(window.id)) pages.retry(window.id) else browser?.loadUrl(dest)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(address, { address = it }, Modifier.weight(1f), label = { Text("Address") },
                singleLine = true, isError = error, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate() }))
            PillButton("Go", { navigate() }, style = PillStyle.Primary)
        }
        if (error) Text("Enter an HTTPS address or a localhost URL.", Modifier.padding(horizontal = 12.dp), color = OrionColors.failedText)
        if (url.isEmpty()) {
            Text(if (window.type == WindowType.Preview) "Enter your development server’s address." else "Enter a web address.",
                Modifier.padding(14.dp), style = OrionType.secondary)
        } else if (pages.needsReload(window.id)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The web page stopped.", style = OrionType.body)
                PillButton("Reload page", { pages.retry(window.id) })
            }
        } else {
            AndroidView(factory = { context -> pages.get(window.id) {
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowContentAccess = false
                        allowFileAccess = false
                    }
                    val initialScroll = window.ui["pageY"]?.toIntOrNull() ?: 0
                    var restore = true
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            pages.rendererGone(window.id, view)
                            return true
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !allowedPage(request.url)
                        override fun onPageStarted(view: WebView, next: String, favicon: Bitmap?) {
                            store.windows.saveUi(window.id, mapOf("url" to next))
                        }
                        override fun onPageFinished(view: WebView, loaded: String) {
                            if (restore) {
                                restore = false
                                view.post { view.scrollTo(0, initialScroll) }
                            }
                        }
                    }
                    setOnScrollChangeListener { _, _, y, _, _ -> if (!restore) store.windows.saveView(window.id, y, mapOf("pageY" to y.toString())) }
                    loadUrl(url)
                }
            }.also { browser = it } }, onRelease = {
                (it.parent as? ViewGroup)?.removeView(it)
                browser = null
            }, modifier = Modifier.fillMaxSize())
            LaunchedEffect(window.ui["url"]) {
                window.ui["url"]?.let { address = it; url = it }
            }
        }
    }
}
