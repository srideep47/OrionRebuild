package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.shell.ShellIcon
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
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
    private val pageHosts = mutableStateMapOf<String, String>()
    private val loading = mutableStateMapOf<String, Int>()
    fun host(id: String): String? = pageHosts[id]
    fun recordHost(id: String, url: String) { pageHosts[id] = Uri.parse(url).host.orEmpty() }
    fun progress(id: String): Int? = loading[id]
    fun updateProgress(id: String, progress: Int) {
        if (progress >= 100) loading.remove(id) else loading[id] = progress.coerceAtLeast(0)
    }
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
        (pageHosts.keys - ids).forEach(pageHosts::remove)
        (loading.keys - ids).forEach(loading::remove)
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
    val official = OfficialAgentApp.entries.firstOrNull { it.name == window.ui["officialApp"] }
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf(window.ui["url"].orEmpty()) }
    var url by rememberSaveable { mutableStateOf(window.ui["url"].orEmpty()) }
    var error by remember { mutableStateOf(false) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    val focus = LocalFocusManager.current
    val navigate = {
        val dest = previewAddress(address)
        error = dest == null
        if (dest != null) {
            focus.clearFocus() // Put the keyboard away so the page is visible.
            url = dest
            store.windows.saveUi(window.id, mapOf("url" to dest))
            if (pages.needsReload(window.id)) pages.retry(window.id) else browser?.loadUrl(dest)
        }
    }
    // The page fills a rounded pane and the address bar sits at the bottom, within reach of the thumb.
    Column(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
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
                    if (official != null) webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            pages.updateProgress(window.id, newProgress)
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            pages.rendererGone(window.id, view)
                            return true
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !allowedPage(request.url)
                        override fun onPageStarted(view: WebView, next: String, favicon: Bitmap?) {
                            if (official == null) store.windows.saveUi(window.id, mapOf("url" to next))
                            // Account redirects can contain one-time parameters. Reopen at the official entry point.
                            else pages.recordHost(window.id, next)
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
            if (official == null) LaunchedEffect(window.ui["url"]) {
                window.ui["url"]?.let { address = it; url = it }
            }
            pages.progress(window.id)?.let { percent ->
                val fraction = percent / 100f
                Box(Modifier.fillMaxWidth().height(3.dp).progressSemantics(fraction).background(OrionColors.surface2)) {
                    Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(OrionColors.accent))
                }
            }
        }
      }
        if (error) Text("Enter an HTTPS address or a localhost URL.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = OrionType.secondary.copy(color = OrionColors.failedText))
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShellIcon(OrionIcons.Back, "Back", { browser?.takeIf { it.canGoBack() }?.goBack() }, fill = OrionColors.glass)
            if (official != null) {
                Text(pages.host(window.id) ?: Uri.parse(official.url).host.orEmpty(), Modifier.weight(1f), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = OrionType.secondary)
                PillButton("Open in Android", { official.openInAndroid(context) })
                ShellIcon(OrionIcons.Reload, "Reload", { browser?.reload() }, fill = Color.Transparent)
            } else {
                Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(16.dp)).background(OrionColors.glass)
                    .padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(address, { address = it }, Modifier.weight(1f),
                        singleLine = true, textStyle = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.label),
                        cursorBrush = SolidColor(OrionColors.accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onGo = { navigate() }),
                        decorationBox = { input ->
                            Box {
                                if (address.isEmpty()) Text("Search or enter address", style = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.secondaryLabel))
                                input()
                            }
                        })
                    ShellIcon(OrionIcons.Reload, "Reload", { if (url.isEmpty()) navigate() else browser?.reload() ?: navigate() },
                        fill = Color.Transparent, side = 40.dp)
                }
            }
        }
    }
}
