package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.legion.orion.rebuild.runtime.LINUX_APP_ERROR
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.ShellIcon
import com.legion.orion.rebuild.ui.theme.*

/** Keep the current page, DOM and history attached to the window while switching tools. */
internal class PreviewPages {
    private val views = mutableMapOf<String, WebView>()
    private val failed = mutableStateMapOf<String, Boolean>()
    private val pageHosts = mutableStateMapOf<String, String>()
    private val loading = mutableStateMapOf<String, Int>()
    private var openIds = emptySet<String>()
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
        openIds = ids
        (failed.keys - ids).forEach(failed::remove)
        (pageHosts.keys - ids).forEach(pageHosts::remove)
        (loading.keys - ids).forEach(loading::remove)
        (views.keys - ids).forEach { id ->
            // A closing window still draws its last page during the exit transition.
            views[id]?.takeIf { it.parent == null }?.let { destroy(id, it) }
        }
    }

    fun release(id: String, view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        if (id !in openIds && views[id] === view) destroy(id, view)
    }

    private fun destroy(id: String, view: WebView) {
        views.remove(id)
        view.stopLoading()
        view.destroy()
    }
}

private fun allowedPage(uri: Uri, context: android.content.Context? = null): Boolean {
    if (uri.scheme == "file" && context != null) {
        val rawPath = uri.path ?: return false
        val root = runCatching { context.filesDir.canonicalPath }.getOrNull() ?: return false
        val target = runCatching { java.io.File(rawPath).canonicalPath }.getOrNull() ?: return false
        return target.startsWith(root)
    }
    val host = uri.host ?: return false
    return uri.userInfo == null && (uri.scheme == "https" ||
        uri.scheme == "http" && host in setOf("localhost", "127.0.0.1"))
}

private fun previewAddress(text: String, context: android.content.Context? = null): String? {
    val raw = text.trim()
    if (raw.isEmpty()) return null
    val value = if ("://" in raw) raw else if (raw.substringBefore(':') in setOf("localhost", "127.0.0.1")) "http://$raw" else "https://$raw"
    val uri = Uri.parse(value)
    return value.takeIf { allowedPage(uri, context) }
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
    var consoleOpen by rememberSaveable { mutableStateOf(false) }
    val consoleLogs = remember { mutableStateListOf<String>() }
    val focus = LocalFocusManager.current
    if (official == null) LaunchedEffect(window.ui["url"]) {
        window.ui["url"]?.let { address = it; url = it }
    }
    val navigate: (String?) -> Unit = { override ->
        val rawInput = override ?: address
        if (override != null) address = override
        val dest = previewAddress(rawInput, context)
        error = dest == null
        if (dest != null) {
            focus.clearFocus()
            url = dest
            store.windows.saveUi(window.id, mapOf("url" to dest))
            if (pages.needsReload(window.id)) pages.retry(window.id) else browser?.loadUrl(dest)
        }
    }
    fun openExternal(raw: String) {
        val cleaned = if ("://" in raw) raw else "https://$raw"
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cleaned)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    // The page fills a rounded pane and the address bar sits at the bottom, within reach of the thumb.
    Column(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
        if (url.isEmpty()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val message = when {
                    window.ui.containsKey(LINUX_APP_ID) -> window.ui[LINUX_APP_ERROR]?.ifEmpty { null } ?: "Opening ${window.title}…"
                    window.type == WindowType.Preview -> "Enter your development server’s address or tap a port below."
                    else -> "Enter a web address or open a local preview server."
                }
                Text(message, style = OrionType.secondary)
                if (!window.ui.containsKey(LINUX_APP_ID)) {
                    Text("Local dev servers", style = OrionType.section)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("localhost:8081", "localhost:5173", "localhost:3000", "localhost:8000").forEach { port ->
                            PillButton(port, { navigate("http://$port") }, style = PillStyle.Tinted)
                        }
                    }
                }
            }
        } else if (pages.needsReload(window.id)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The web page stopped.", style = OrionType.body)
                PillButton("Reload page", { pages.retry(window.id) }, style = PillStyle.Primary)
            }
        } else {
            AndroidView(factory = { context -> pages.get(window.id) {
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowContentAccess = false
                        allowFileAccess = url.startsWith("file://")
                    }
                    val initialScroll = window.ui["pageY"]?.toIntOrNull() ?: 0
                    var restore = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            pages.updateProgress(window.id, newProgress)
                        }
                        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                            val line = "${msg.messageLevel().name.first()}: ${msg.message()} (${msg.lineNumber()})"
                            if (consoleLogs.size >= 120) consoleLogs.removeAt(0)
                            consoleLogs.add(line)
                            return false
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            pages.rendererGone(window.id, view)
                            return true
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !allowedPage(request.url, context)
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
                pages.release(window.id, it)
                browser = null
            }, modifier = Modifier.fillMaxSize())
            pages.progress(window.id)?.let { percent ->
                val fraction = percent / 100f
                Box(Modifier.fillMaxWidth().height(3.dp).progressSemantics(fraction).background(OrionColors.surface2)) {
                    Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(OrionColors.accent))
                }
            }
        }
      }
        if (consoleOpen) {
            Column(Modifier.fillMaxWidth().height(120.dp).padding(top = 6.dp).clip(RoundedCornerShape(12.dp))
                .background(OrionColors.surface2).verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Dev Console (${consoleLogs.size})", style = OrionType.section)
                if (consoleLogs.isEmpty()) Text("No console messages recorded.", style = OrionType.secondary)
                consoleLogs.forEach { msg ->
                    Text(msg, style = OrionType.code.copy(fontSize = 11.5.sp,
                        color = if (msg.startsWith("E:")) OrionColors.failedText else OrionColors.label))
                }
            }
        }
        if (error) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter an HTTPS address or a localhost URL.", Modifier.weight(1f),
                style = OrionType.secondary.copy(color = OrionColors.failedText))
            PillButton("Open in Android browser", { openExternal(address) })
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 300.dp
            val iconSide = if (compact) (maxWidth / 6).coerceIn(28.dp, 38.dp) else 44.dp
            Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                ShellIcon(OrionIcons.Back, "Back", { browser?.takeIf { it.canGoBack() }?.goBack() },
                    fill = OrionColors.glass, side = iconSide)
                if (!compact && official == null) {
                    ShellIcon(OrionIcons.Forward, "Forward", { browser?.takeIf { it.canGoForward() }?.goForward() },
                        fill = OrionColors.glass, side = iconSide)
                }
                if (official != null) {
                    Text(pages.host(window.id) ?: Uri.parse(official.url).host.orEmpty(), Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = OrionType.secondary)
                    if (compact) ShellIcon(OrionIcons.OpenWindow, "Open in Android", { official.openInAndroid(context) }, side = iconSide)
                    else PillButton("Open in Android", { official.openInAndroid(context) })
                    ShellIcon(OrionIcons.Reload, "Reload", { browser?.reload() }, fill = Color.Transparent, side = iconSide)
                } else {
                    Row(Modifier.weight(1f).height(if (compact) 42.dp else 48.dp)
                        .clip(RoundedCornerShape(16.dp)).background(OrionColors.glass)
                        .padding(start = if (compact) 8.dp else 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(address, { address = it }, Modifier.weight(1f).onPreviewKeyEvent { event ->
                            if (event.key != Key.Enter && event.key != Key.NumPadEnter) false
                            else {
                                if (event.type == KeyEventType.KeyUp) navigate(null)
                                true
                            }
                        },
                            singleLine = true, textStyle = OrionType.body.copy(fontSize = 15.5.sp, color = OrionColors.label),
                            cursorBrush = SolidColor(OrionColors.accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                            keyboardActions = KeyboardActions(onGo = { navigate(null) }),
                            decorationBox = { input ->
                                Box {
                                    if (address.isEmpty()) Text(if (compact) "Address" else "Search or enter address",
                                        style = OrionType.body.copy(fontSize = 15.5.sp, color = OrionColors.secondaryLabel),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    input()
                                }
                            })
                        ShellIcon(OrionIcons.Reload, "Reload", { if (url.isEmpty()) navigate(null) else browser?.reload() ?: navigate(null) },
                            fill = Color.Transparent, side = minOf(iconSide, 40.dp))
                    }
                    if (!compact && url.isNotEmpty()) {
                        ShellIcon(OrionIcons.Copy, "Copy URL", {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("URL", url))
                        }, fill = Color.Transparent, side = iconSide)
                        ShellIcon(OrionIcons.Editor, "Dev console", { consoleOpen = !consoleOpen },
                            fill = if (consoleOpen) OrionColors.accentTint else Color.Transparent, side = iconSide)
                    }
                }
            }
        }
    }
}
