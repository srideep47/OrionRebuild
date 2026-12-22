package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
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
import com.legion.orion.rebuild.ui.theme.*

/** Keep the live DOM and navigation history until the shell window itself closes. */
internal class PreviewPages {
    private class Page(val view: WebView) {
        var visible = false
        var showConsole = false
        val console = ArrayDeque<String>(120)
    }

    private val views = mutableMapOf<String, Page>()
    private val failed = mutableStateMapOf<String, Boolean>()
    private val pageHosts = mutableStateMapOf<String, String>()
    private val loading = mutableStateMapOf<String, Int>()
    private val console = mutableStateMapOf<String, List<String>>()
    private var openIds = emptySet<String>()
    private val history = mutableStateMapOf<String, Pair<Boolean, Boolean>>()

    /** The window on screen that can open Android's file picker for its page. */
    val pickers = mutableMapOf<String, (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean>()

    /** Whether the page can go back and forward. */
    fun history(id: String): Pair<Boolean, Boolean> = history[id] ?: (false to false)
    fun recordHistory(id: String, view: WebView) {
        if (views[id]?.view === view) history[id] = view.canGoBack() to view.canGoForward()
    }

    fun captureView(id: String): WebView? = views[id]?.takeIf {
        it.visible && it.view.isAttachedToWindow && it.view.isShown
    }?.view
    fun host(id: String): String? = pageHosts[id]
    fun recordHost(id: String, url: String) { pageHosts[id] = Uri.parse(url).host.orEmpty() }
    fun progress(id: String): Int? = loading[id]
    fun updateProgress(id: String, view: WebView, progress: Int) {
        if (views[id]?.let { it.view === view && it.visible } != true) return
        if (progress >= 100) loading.remove(id) else loading[id] = progress.coerceAtLeast(0)
    }

    fun console(id: String): List<String> = console[id].orEmpty()

    fun recordConsole(id: String, view: WebView, message: ConsoleMessage) {
        val page = views[id]?.takeIf { it.view === view } ?: return
        val logs = page.console
        if (logs.size == 120) logs.removeAt(0)
        logs.addLast("${message.messageLevel().name.first()}: ${message.message()} (${message.lineNumber()})")
        if (page.visible && page.showConsole) console[id] = logs.toList()
    }

    fun get(id: String, url: String, create: () -> WebView): WebView {
        views[id]?.let { return it.view }
        val view = create()
        views[id] = Page(view)
        require(PreviewPolicy.accepts(url))
        view.loadUrl(url)
        return view
    }

    fun setVisible(id: String, view: WebView, visible: Boolean, showConsole: Boolean) {
        val page = views[id]?.takeIf { it.view === view } ?: return
        if (page.visible == visible && page.showConsole == showConsole) return
        page.visible = visible
        page.showConsole = showConsole
        if (visible) updateProgress(id, view, view.progress) else loading.remove(id)
        if (visible && showConsole) console[id] = page.console.toList() else console.remove(id)
    }

    fun needsReload(id: String) = failed[id] == true
    fun retry(id: String) { failed.remove(id) }

    fun rendererGone(id: String, view: WebView) {
        val page = views[id]?.takeIf { it.view === view } ?: return
        failed[id] = true
        destroy(id, page, stopLoading = false)
    }

    fun retain(ids: Set<String>) {
        openIds = ids
        (failed.keys - ids).forEach(failed::remove)
        (pageHosts.keys - ids).forEach(pageHosts::remove)
        (loading.keys - ids).forEach(loading::remove)
        (history.keys - ids).forEach(history::remove)
        (console.keys - ids).forEach(console::remove)
        (views.keys - ids).forEach { id ->
            // A closing window still draws its last page during the exit transition.
            views[id]?.takeIf { it.view.parent == null }?.let { destroy(id, it) }
        }
    }

    fun release(id: String, view: WebView) {
        val page = views[id]?.takeIf { it.view === view } ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        setVisible(id, view, visible = false, showConsole = false)
        if (id !in openIds) destroy(id, page)
    }

    fun close() {
        views.toMap().forEach { (id, page) -> destroy(id, page) }
        retain(emptySet())
    }

    /** A page with Orion's rules. It works the same on screen and while an agent uses it in the background. */
    @SuppressLint("SetJavaScriptEnabled")
    fun build(context: Context, window: ShellWindow, store: ShellStore, official: OfficialAgentApp?): WebView {
        val page = WebView(context)
        page.apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowContentAccess = false
                allowFileAccess = false
            }
            val initialScroll = window.ui["pageY"]?.toIntOrNull() ?: 0
            var restore = true
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    updateProgress(window.id, view, newProgress)
                }
                override fun onShowFileChooser(view: WebView, page: ValueCallback<Array<Uri>>, request: FileChooserParams): Boolean =
                    pickers[window.id]?.invoke(page, request) ?: run { page.onReceiveValue(null); true }
                override fun onJsAlert(view: WebView, from: String, message: String, result: JsResult) = unseen(window.id, view, message, result)
                override fun onJsConfirm(view: WebView, from: String, message: String, result: JsResult) = unseen(window.id, view, message, result)
                override fun onJsPrompt(view: WebView, from: String, message: String, value: String?, result: JsPromptResult) = unseen(window.id, view, message, result)
                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    recordConsole(window.id, page, msg)
                    return false
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    rendererGone(window.id, view)
                    return true
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !PreviewPolicy.accepts(request.url.toString())
                override fun onPageStarted(view: WebView, next: String, favicon: Bitmap?) {
                    if (official == null) store.windows.saveUi(window.id, mapOf("url" to next))
                    // Account redirects can contain one-time parameters. Reopen at the official entry point.
                    else recordHost(window.id, next)
                }
                override fun doUpdateVisitedHistory(view: WebView, next: String, isReload: Boolean) =
                    recordHistory(window.id, view)
                override fun onPageFinished(view: WebView, loaded: String) {
                    if (restore) {
                        restore = false
                        view.post { view.scrollTo(0, initialScroll) }
                    }
                }
            }
            setOnScrollChangeListener { _, _, y, _, _ -> if (!restore) store.windows.saveView(window.id, y, mapOf("pageY" to y.toString())) }
        }
        return page
    }

    private val dialogs = mutableMapOf<String, String>()

    /** Nobody can answer a dialog of a page that is not on screen, so it is dismissed and reported to the agent. */
    private fun unseen(id: String, view: WebView, message: String, result: JsResult): Boolean {
        if (view.isAttachedToWindow && view.isShown) return false
        dialogs[id] = message.take(300)
        result.cancel()
        return true
    }

    fun dialog(id: String): String? = dialogs.remove(id)
    fun live(id: String) = id in views
    fun logs(id: String): List<String> = views[id]?.console?.toList().orEmpty()

    private fun destroy(id: String, page: Page, stopLoading: Boolean = true) {
        views.remove(id)
        dialogs.remove(id)
        loading.remove(id)
        console.remove(id)
        (page.view.parent as? ViewGroup)?.removeView(page.view)
        if (stopLoading) page.view.stopLoading()
        page.view.destroy()
    }
}

@Composable
internal fun PreviewWindow(window: ShellWindow, store: ShellStore, pages: PreviewPages) {
    val official = OfficialAgentApp.entries.firstOrNull { it.name == window.ui["officialApp"] }
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf(window.ui["url"].orEmpty()) }
    var url by remember(window.id) { mutableStateOf(window.ui["url"].orEmpty().takeIf(PreviewPolicy::accepts).orEmpty()) }
    var error by remember(window.id) { mutableStateOf(address.isNotEmpty() && url.isEmpty()) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var consoleOpen by rememberSaveable { mutableStateOf(false) }
    val consoleLogs = pages.console(window.id)
    val renderVisible = LocalWindowRenderVisible.current
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val active = LocalWindowActive.current
    LaunchedEffect(window.id, active) {
        if (active && browser?.hasFocus() != true) keyboard?.hide()
    }
    if (official == null) LaunchedEffect(window.ui["url"]) {
        window.ui["url"]?.let {
            address = it
            url = it.takeIf(PreviewPolicy::accepts).orEmpty()
            error = it.isNotEmpty() && url.isEmpty()
        }
    }
    val navigate: (String?) -> Unit = { override ->
        val rawInput = override ?: address
        if (override != null) address = override
        val dest = PreviewPolicy.open(rawInput)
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
        val uri = Uri.parse(cleaned)
        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    // A page waits for its answer, so every path out of the picker gives one, even if it is "nothing chosen".
    var waiting by remember(window.id) { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val page = waiting
        waiting = null
        page?.onReceiveValue(chosenFiles(result.resultCode, result.data))
    }
    DisposableEffect(window.id) {
        val open: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean = { page, request ->
            waiting?.onReceiveValue(null)
            waiting = page
            val intent = request.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE,
                request.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
            if (runCatching { picker.launch(intent) }.isFailure) {
                waiting = null
                page.onReceiveValue(null)
            }
            true
        }
        pages.pickers[window.id] = open
        onDispose {
            if (pages.pickers[window.id] === open) pages.pickers.remove(window.id)
            waiting?.onReceiveValue(null)
            waiting = null
        }
    }
    val (canBack, canForward) = pages.history(window.id)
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
            AndroidView(factory = { context -> pages.get(window.id, url) {
                pages.build(context, window, store, official)
            }.also { browser = it } }, update = { pages.setVisible(window.id, it, renderVisible, consoleOpen) }, onRelease = {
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BarIcon(OrionIcons.Back, "Back", enabled = canBack) { browser?.takeIf { it.canGoBack() }?.goBack() }
            Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(OrionColors.surface2)
                .padding(start = 18.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (official != null) Text(pages.host(window.id) ?: Uri.parse(official.url).host.orEmpty(), Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = OrionType.body.copy(fontSize = 15.5.sp))
                else {
                    var editing by remember { mutableStateOf(false) }
                    BasicTextField(address, { address = it }, Modifier.weight(1f).onFocusChanged { editing = it.isFocused }.onPreviewKeyEvent { event ->
                        if (event.key != Key.Enter && event.key != Key.NumPadEnter) false
                        else {
                            if (event.type == KeyEventType.KeyUp) navigate(null)
                            true
                        }
                    },
                        singleLine = true,
                        // At rest only the site's name shows. The full address appears while you edit it.
                        textStyle = OrionType.body.copy(fontSize = 15.5.sp, color = if (editing || address.isEmpty()) OrionColors.label else Color.Transparent),
                        cursorBrush = SolidColor(OrionColors.accent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onGo = { navigate(null) }),
                        decorationBox = { input ->
                            Box {
                                if (address.isEmpty()) Text("Search or enter address",
                                    style = OrionType.body.copy(fontSize = 15.5.sp, color = OrionColors.secondaryLabel),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                else if (!editing) Text(siteName(address), style = OrionType.body.copy(fontSize = 15.5.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                input()
                            }
                        })
                }
                val busy = pages.progress(window.id) != null
                if (url.isNotEmpty()) BarIcon(if (busy) OrionIcons.Xmark else OrionIcons.Reload, if (busy) "Stop loading" else "Reload",
                    size = if (busy) 14.dp else 18.dp) {
                    val page = browser
                    when {
                        busy -> page?.stopLoading()
                        page != null -> page.reload()
                        official == null -> navigate(null)
                        else -> pages.retry(window.id)
                    }
                }
            }
            Box {
                var menu by remember { mutableStateOf(false) }
                BarIcon(OrionIcons.More, "Page options") { menu = true }
                if (menu) OrionContextMenu(buildList {
                    if (canForward) add(OrionMenuAction("Forward", { browser?.takeIf { it.canGoForward() }?.goForward() }, OrionIcons.Forward))
                    if (official == null && url.isNotEmpty()) add(OrionMenuAction("Copy address", {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("URL", url))
                    }, OrionIcons.Copy))
                    if (official != null) add(OrionMenuAction("Open in Android", { official.openInAndroid(context) }, OrionIcons.OpenWindow))
                    else if (url.isNotEmpty()) add(OrionMenuAction("Open in Android browser", { openExternal(url) }, OrionIcons.OpenWindow))
                    add(OrionMenuAction("Console", { consoleOpen = !consoleOpen }, OrionIcons.Terminal, checked = consoleOpen))
                }, { menu = false })
            }
        }
    }
}

@Composable
internal fun BarIcon(icon: ImageVector, label: String, enabled: Boolean = true, size: Dp = 20.dp, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size), tint = if (enabled) OrionColors.label else OrionColors.secondaryLabel.copy(alpha = .4f))
    }
}

/** "github.com" for a site, "localhost:5173" for a local server. */
internal fun siteName(address: String): String =
    address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').removePrefix("www.").ifEmpty { address }

/** One file or several. Null tells the page that nothing was chosen. */
private fun chosenFiles(code: Int, data: Intent?): Array<Uri>? {
    if (code != android.app.Activity.RESULT_OK || data == null) return null
    val many = data.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
    return many.ifEmpty { listOfNotNull(data.data) }.takeIf { it.isNotEmpty() }?.toTypedArray()
}
