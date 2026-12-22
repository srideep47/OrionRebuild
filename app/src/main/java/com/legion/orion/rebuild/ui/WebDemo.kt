package com.legion.orion.rebuild.ui

import android.content.Context
import android.os.FileObserver
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.OrionType
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*
import java.io.File
import java.security.MessageDigest

internal const val DEMO_SOURCE = "demoSourceRevision"
internal const val DEMO_DIGEST = "testedDemoSha256"

enum class DemoRequest { Create, Resume }

internal fun demoRequest(raw: String): DemoRequest? {
    val text = raw.lowercase().trim().trimEnd('.', '!').replace(",", "")
        .replace(Regex("""\s+"""), " ").removePrefix("orion ").removePrefix("please ")
    return when (text) {
        "create a demo project run its tests and open the preview next to the editor",
        "create a demo project and run its tests", "run web demo" -> DemoRequest.Create
        "resume web demo", "resume demo project" -> DemoRequest.Resume
        else -> null
    }
}

data class DemoProgress(
    val request: DemoRequest,
    val project: Project? = null,
    val running: Boolean = false,
    val message: String = "",
    val digest: String? = null,
)

internal fun demoDigest(html: String): String =
    MessageDigest.getInstance("SHA-256").digest(html.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun demoSource(project: Project, name: String = "index.html"): String {
    require(name == "index.html" || name == "tests.js")
    val file = File(project.root, name)
    require(file.canonicalFile == file.absoluteFile && file.isFile && file.length() in 1..262144) {
        "Check $name. It must be a local file under 256 KiB."
    }
    return file.inputStream().use { input ->
        val bytes = ByteArray(262145)
        var size = 0
        while (size < bytes.size) {
            val n = input.read(bytes, size, bytes.size - size)
            if (n < 0) break
            size += n
        }
        require(size in 1..262144) { "Check the size of $name." }
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, 0, size)).toString()
    }
}

// A dedicated, offline page with no Android bridge, filesystem access or external navigation.
private open class LocalPageClient : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
}

private fun localPage(context: Context) = WebView(context).apply {
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.blockNetworkLoads = true
    settings.javaScriptEnabled = true
    webViewClient = LocalPageClient()
}

private fun WebView.renderSource(html: String) =
    loadDataWithBaseURL(null, html, "text/html", "utf-8", null)

internal fun demoTestError(result: String?): String? = when (result) {
    "\"passed\"" -> null
    "\"initial\"" -> "Expected an initial count of zero."
    "\"increment\"" -> "Add one did not change zero to one."
    "\"repeat\"" -> "Two clicks did not produce two."
    "\"reset\"" -> "Reset did not return the count to zero."
    else -> "The page did not complete its counter tests. Check the script and controls."
}

internal suspend fun runDemoTests(context: Context, html: String, tests: String) {
    val page = localPage(context)
    try {
        val result = CompletableDeferred<String?>()
        page.webViewClient = object : LocalPageClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                if (!result.isCompleted) view.evaluateJavascript(tests) { result.complete(it) }
            }
        }
        page.renderSource(html)
        val reply = withTimeoutOrNull(12000) { result.await() ?: "null" }
            ?: error("The offline WebView did not finish in 12 seconds.")
        demoTestError(reply)?.let { error(it) }
    } finally {
        page.webViewClient = LocalPageClient()
        page.stopLoading()
        page.destroy()
    }
}

internal fun hasDemoEdits(id: String, windows: List<ShellWindow>, sessions: Map<String, ProjectState>) =
    windows.any { window ->
        window.open && window.projectId == id && sessions[window.id]?.openDocuments?.any {
            (it.relativePath == "index.html" || it.relativePath == "tests.js") && (it.isDirty || it.recovery != null)
        } == true
    }

internal enum class DemoFiles { Checking, Passed, Changed, TestsChanged, Missing }

internal data class DemoSnapshot(val status: DemoFiles, val html: String? = null)

internal fun readDemoSnapshot(project: Project, digest: String, tests: String): DemoSnapshot {
    val html = demoSource(project)
    if (demoDigest(html) != digest) return DemoSnapshot(DemoFiles.Changed)
    if (demoSource(project, "tests.js") != tests) return DemoSnapshot(DemoFiles.TestsChanged)
    return DemoSnapshot(DemoFiles.Passed, html)
}

// Watch the directory, since editor saves replace the file with an atomic rename.
@Suppress("DEPRECATION") // FileObserver(File, ...) needs API 29.
private fun demoChanges(project: Project) = callbackFlow {
    val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or
        FileObserver.DELETE or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
    val observer = object : FileObserver(project.root.absolutePath, mask) {
        override fun onEvent(event: Int, path: String?) {
            if (path == null || path == "index.html" || path == "tests.js") trySend(Unit)
        }
    }
    observer.startWatching()
    trySend(Unit)
    awaitClose { observer.stopWatching() }
}.conflate()

@Composable
internal fun DemoPreview(project: Project?, digest: String, dirty: Boolean, busy: Boolean, review: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var source by remember(project?.id, digest) { mutableStateOf<String?>(null) }
    var status by remember(project?.id, digest) { mutableStateOf(DemoFiles.Checking) }
    LaunchedEffect(project?.id, digest) {
        if (project == null) {
            status = DemoFiles.Missing
            return@LaunchedEffect
        }
        demoChanges(project).map {
            try {
                val tests = context.assets.open("starters/web-demo/tests.js").bufferedReader().use { it.readText() }
                readDemoSnapshot(project, digest, tests)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { DemoSnapshot(DemoFiles.Missing) }
        }.flowOn(Dispatchers.IO).collect { result ->
            status = result.status
            // Keep a live tested page, never execute later edits before a reviewed run.
            result.html?.let { source = it }
        }
    }
    val label = when {
        dirty -> "Unsaved edits. Save before testing."
        status == DemoFiles.Passed -> "4/4 checks passed"
        status == DemoFiles.Checking -> "Checking saved files"
        status == DemoFiles.TestsChanged -> "Tests changed. Restore tests.js."
        status == DemoFiles.Changed -> "Source changed. Retest to refresh."
        else -> "Demo files unavailable"
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f).padding(end = 6.dp), style = OrionType.secondary)
            PillButton(if (busy) "Review task" else "Retest", review, style = PillStyle.Tinted,
                enabled = busy || (project != null && !dirty && status in setOf(DemoFiles.Passed, DemoFiles.Changed)))
        }
        source?.let { OfflinePage(it) }
    }
}

@Composable
internal fun OfflinePage(html: String) {
    key(html) {
        AndroidView(factory = { localPage(it).apply { renderSource(html) } },
            modifier = Modifier.fillMaxSize(), onRelease = { it.destroy() }, update = {})
    }
}
