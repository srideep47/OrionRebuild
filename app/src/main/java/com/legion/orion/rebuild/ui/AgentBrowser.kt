package com.legion.orion.rebuild.ui

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.OrionScreenCapturer
import com.legion.orion.rebuild.ui.theme.OrionSheet
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/** One question about what an agent may do in the browser. */
internal class BrowserAsk(val title: String, val detail: String, val yes: String) {
    val answer = CompletableDeferred<Boolean>()
}

/** What may happen on a page. Kept free of Android so the rules can be tested. */
internal object BrowserRules {
    private val consequential = Regex("""(?i)\b(buy|pay|purchase|order|checkout|subscribe|donate|transfer|withdraw|send|post|publish|submit|reply|""" +
        """delete|remove|erase|confirm|accept|agree|allow|authori[sz]e|approve|sign up|register|create account|book|reserve|invite|share|merge|deploy)\b""")

    fun local(host: String) = host.lowercase() in setOf("localhost", "127.0.0.1")
    /** Buttons that spend, send, publish, agree to or delete something are the user's decision each time. */
    fun needsYes(host: String, label: String) = !local(host) && consequential.containsMatchIn(label)
    /** Passwords, codes and card numbers on real sites are typed by the user, never by an agent. */
    fun mayType(host: String, secret: Boolean) = !secret || local(host)
}

/**
 * Lets an agent use Orion's own browser in its project: open a page, read it, click and type. Pages load in the
 * background in a normal browser window, so the user can open it at any time and see the same page.
 *
 * Local development pages are free to use. Any other site is asked about once, because the user may be signed in there.
 */
internal class AgentBrowser(private val context: Context, private val store: ShellStore, private val pages: PreviewPages) {
    var ask by mutableStateOf<BrowserAsk?>(null)
        private set
    private val turn = Mutex()
    private val asking = Mutex()
    private val allowed = mutableSetOf<Pair<String, String>>()
    private val refused = mutableMapOf<Pair<String, String>, Long>()
    private val lastTab = mutableMapOf<String, String>()

    fun answer(question: BrowserAsk, yes: Boolean) { question.answer.complete(yes) }
    fun forget(projectId: String) { allowed.removeAll { it.first == projectId }; refused.keys.removeAll { it.first == projectId } }
    fun close() { ask?.answer?.complete(false); ask = null }

    /** Asks the owner one question. Also used by Orion's own controls, so only one is ever on screen. */
    suspend fun confirm(title: String, detail: String, yes: String): Boolean = asking.withLock {
        val question = BrowserAsk(title, detail, yes)
        ask = question
        try { withTimeoutOrNull(110_000) { question.answer.await() } == true } finally { ask = null }
    }

    private suspend fun permit(project: Project, host: String) {
        val key = project.id to host
        if (BrowserRules.local(host) || key in allowed) return
        check(refused[key]?.let { SystemClock.elapsedRealtime() - it < 180_000 } != true) {
            "The user did not allow $host. Do not retry. Ask them in chat." }
        if (confirm("Let the agent use $host?",
                "It can read and click on this site for ${project.name}, including anything you are signed in to. Orion still asks before it sends, buys or deletes.", "Allow")) allowed += key
        else {
            refused[key] = SystemClock.elapsedRealtime()
            error("The user did not allow $host. Do not retry. Ask them in chat.")
        }
    }

    private fun tabs(project: Project): List<ShellWindow> = store.state.value.windows.filter {
        it.open && it.projectId == project.id && it.type in setOf(WindowType.Browser, WindowType.Preview) && it.ui["officialApp"] == null
    }

    private fun tab(project: Project, id: String): ShellWindow {
        val open = tabs(project)
        if (id.isNotBlank()) return open.firstOrNull { it.id == id } ?: error("No such tab. Run orionctl browser tabs.")
        return open.firstOrNull { it.id == lastTab[project.id] } ?: open.singleOrNull()
            ?: error(if (open.isEmpty()) "Open a page first with orionctl browser open URL." else "Several tabs are open. Pass --tab ID from orionctl browser tabs.")
    }

    /** The live page of a tab. It is created and laid out here when its window is not on screen. */
    private fun page(window: ShellWindow): WebView {
        val url = window.ui["url"]?.takeIf(PreviewPolicy::accepts) ?: error("This tab has no page yet.")
        if (pages.needsReload(window.id)) pages.retry(window.id)
        val view = pages.get(window.id, url) { pages.build(context, window, store, null) }
        if (!view.isAttachedToWindow && (view.width == 0 || view.height == 0)) {
            val density = context.resources.displayMetrics.density
            val width = (412 * density).toInt()
            val height = (840 * density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
        }
        return view
    }

    private suspend fun settle(view: WebView) {
        delay(350)
        withTimeoutOrNull(12_000) { while (view.progress < 100) delay(120) }
        delay(250)
    }

    private suspend fun run(view: WebView, script: String): JSONObject {
        val reply = CompletableDeferred<String?>()
        view.evaluateJavascript(script) { reply.complete(it) }
        val raw = withTimeoutOrNull(8_000) { reply.await() } ?: error("The page did not answer. It may still be loading.")
        val text = JSONTokener(raw).nextValue() as? String ?: error("The page could not be read.")
        return JSONObject(text).also { check(!it.has("moved")) { "The page moved to another site. Read it again." } }
    }

    /** A page that is not on screen paints nothing. For a picture it is laid behind the desktop for a moment. */
    private suspend fun <T> painted(view: WebView, picture: suspend () -> T): T {
        val behind = (context as? android.app.Activity)?.findViewById<android.view.ViewGroup>(android.R.id.content)
        if (view.isAttachedToWindow || view.parent != null || behind == null) return picture()
        behind.addView(view, 0, android.widget.FrameLayout.LayoutParams(view.width, view.height))
        try {
            val drawn = CompletableDeferred<Unit>()
            view.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { drawn.complete(Unit) }
            })
            withTimeoutOrNull(2_000) { drawn.await() }
            delay(200)
            return picture()
        } finally { if (view.parent === behind) behind.removeView(view) }
    }

    private fun site(view: WebView): Uri = Uri.parse(view.url?.takeIf(PreviewPolicy::accepts) ?: error("The page did not load."))

    private suspend fun read(project: Project, window: ShellWindow, view: WebView, from: Int = 0, limit: Int = 6_000): JSONObject {
        val place = site(view)
        permit(project, place.host.orEmpty())
        val found = run(view, PageScript.read(place.authority.orEmpty(), from, limit))
        return found.put("tab", window.id).also { result ->
            pages.dialog(window.id)?.let { result.put("dialogDismissed", it) }
        }
    }

    suspend fun handle(project: Project, request: JSONObject, output: (String) -> File): JSONObject = turn.withLock {
        withContext(Dispatchers.Main.immediate) { perform(project, request, output) }
    }

    private suspend fun perform(project: Project, request: JSONObject, output: (String) -> File): JSONObject {
        val action = request.optString("reference")
        val text = request.optString("text")
        if (action == "tabs") return JSONObject().put("tabs", JSONArray(tabs(project).map { window ->
            val host = window.ui["url"]?.let { Uri.parse(it).host }.orEmpty()
            JSONObject().put("tab", window.id).put("site", host).put("current", window.id == lastTab[project.id])
        }))
        if (action == "open") {
            val url = PreviewPolicy.address(text) ?: error("Use an HTTPS address or a localhost URL.")
            permit(project, Uri.parse(url).host.orEmpty())
            val show = request.optBoolean("show")
            val reused = tabs(project).firstOrNull { it.id == lastTab[project.id] && it.ui["agentPage"] == "1" }
            val window = reused ?: store.windows.open(WindowType.Browser, project.id, siteName(url), background = true,
                initialUi = mapOf("url" to url, "agentPage" to "1", "min" to "1"))
            lastTab[project.id] = window.id
            val fresh = reused == null || !pages.live(window.id)
            if (reused != null) store.windows.saveUi(window.id, mapOf("url" to url))
            val view = page(store.state.value.windows.first { it.id == window.id })
            if (!fresh) view.loadUrl(url)
            if (show) store.windows.focus(window.id)
            settle(view)
            return read(project, window, view)
        }
        val window = tab(project, request.optString("tab"))
        lastTab[project.id] = window.id
        if (action == "show") { store.windows.focus(window.id); return JSONObject().put("tab", window.id) }
        if (action == "close") { store.windows.close(window.id); return JSONObject().put("closed", window.id) }
        val existed = pages.live(window.id)
        val view = page(window)
        if (!existed) settle(view)
        when (action) {
            "read" -> return read(project, window, view, request.optInt("from").coerceAtLeast(0), 12_000)
            "back", "forward", "reload" -> {
                permit(project, site(view).host.orEmpty())
                when (action) {
                    "back" -> { check(view.canGoBack()) { "There is no earlier page." }; view.goBack() }
                    "forward" -> { check(view.canGoForward()) { "There is no later page." }; view.goForward() }
                    else -> view.reload()
                }
                settle(view)
                return read(project, window, view)
            }
            "wait" -> {
                require(text.isNotBlank()) { "Say which words to wait for." }
                val place = site(view)
                permit(project, place.host.orEmpty())
                val seen = withTimeoutOrNull(request.optInt("seconds", 15).coerceIn(1, 60) * 1000L) {
                    while (!run(view, PageScript.contains(site(view).authority.orEmpty(), text)).getBoolean("found")) delay(400)
                    true
                } == true
                return JSONObject().put("found", seen).put("tab", window.id)
            }
            "scroll" -> {
                val place = site(view)
                permit(project, place.host.orEmpty())
                return run(view, PageScript.scroll(place.authority.orEmpty(), if (text == "up") -1 else 1)).put("tab", window.id)
            }
            "console" -> {
                permit(project, site(view).host.orEmpty())
                return JSONObject().put("console", JSONArray(pages.logs(window.id).takeLast(60).map { it.take(400) })).put("tab", window.id)
            }
            "js" -> {
                val place = site(view)
                check(BrowserRules.local(place.host.orEmpty())) { "Scripts run on local development pages only. Use read, click and type here." }
                return run(view, PageScript.evaluate(place.authority.orEmpty(), text)).put("tab", window.id)
            }
            "screenshot" -> {
                permit(project, site(view).host.orEmpty())
                val path = request.optString("out").ifBlank { ".orion/screenshots/browser-${System.currentTimeMillis()}.png" }
                val file = output(path)
                val (width, height) = painted(view) { OrionScreenCapturer.captureView(file, view).getOrThrow() }
                return JSONObject().put("relativePath", path).put("width", width).put("height", height).put("tab", window.id)
            }
            "click", "type" -> {
                val place = site(view)
                val host = place.host.orEmpty()
                val authority = place.authority.orEmpty()
                permit(project, host)
                val ref = request.optString("ref").removePrefix("e").toIntOrNull() ?: error("Use a ref such as e12 from orionctl browser read.")
                val enter = request.optBoolean("enter")
                val target = run(view, PageScript.probe(authority, ref))
                check(!target.has("gone")) { "That element is no longer on the page. Read the page again." }
                val label = target.optString("name")
                if (action == "type") check(BrowserRules.mayType(host, target.optBoolean("secret"))) {
                    "Passwords, codes and card details are typed by the user. Ask them to open this tab and fill it in." }
                val effect = if (action == "click") label else if (enter) target.optString("submit") else ""
                if (BrowserRules.needsYes(host, effect) &&
                    !confirm("Press \"${effect.take(60)}\" on $host?", "The agent in ${project.name} wants to do this on your behalf.", "Press it"))
                    error("The user said no to \"${effect.take(60)}\". Do not retry. Ask them in chat.")
                val done = run(view, if (action == "click") PageScript.click(authority, ref, label)
                    else PageScript.type(authority, ref, label, text, enter))
                check(!done.has("gone")) { "The page changed before the action. Read it again." }
                check(!done.has("problem")) { done.getString("problem") }
                settle(view)
                return read(project, window, view)
            }
            else -> error("Use open, tabs, read, click, type, scroll, wait, back, forward, reload, screenshot, console, js, show or close.")
        }
    }
}

/** The scripts an agent action runs in the page. Each one first checks that the page is still the expected site. */
internal object PageScript {
    private fun wrap(host: String, body: String) =
        "(function(){try{if(location.host!==${JSONObject.quote(host)})return JSON.stringify({moved:true});$COMMON$body}" +
            "catch(e){return JSON.stringify({problem:String(e).slice(0,300)})}})()"

    private const val COMMON = """
var tidy=function(t){return String(t||'').replace(/\s+/g,' ').trim()};
var name=function(e){var l=e.labels&&e.labels[0];return tidy(e.getAttribute('aria-label')||(l&&l.innerText)||e.innerText||
(/^(submit|button|reset)$/.test(e.type)?e.value:'')||e.placeholder||e.title||e.alt||e.name).slice(0,120)};
var secret=function(e){return e.type==='password'||/password|one-time|cc-/i.test(e.autocomplete||'')||
/passw|cvv|cvc|card.?num|\bssn\b|\biban\b|\botp\b/i.test((e.name||'')+' '+(e.id||'')+' '+(e.placeholder||''))};
var shown=function(e){var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.display!=='none'};
var pick=function(n){var e=(window.__orionRefs||[])[n-1];return e&&e.isConnected?e:null};
"""

    fun read(host: String, from: Int, limit: Int) = wrap(host, """
var refs=[],out=[],left=0;
document.querySelectorAll('a[href],button,input:not([type=hidden]),select,textarea,summary,[role=button],[role=link],[role=tab],[role=checkbox],[role=menuitem],[role=option],[contenteditable=""],[contenteditable=true],[onclick]').forEach(function(e){
if(!shown(e))return;if(refs.length>=140){left++;return}
refs.push(e);var o={ref:'e'+refs.length,kind:(e.getAttribute('role')||(e.tagName==='INPUT'?e.type:e.tagName)).toLowerCase(),name:name(e)};
if(secret(e))o.secret=true;else if('value' in e&&/INPUT|TEXTAREA|SELECT/.test(e.tagName)&&e.value)o.value=String(e.value).slice(0,120);
if(e.checked)o.checked=true;if(e.disabled)o.disabled=true;out.push(o)});
window.__orionRefs=refs;var t=(document.body?document.body.innerText:'').replace(/[ \t]+/g,' ').replace(/\n{3,}/g,'\n\n');
return JSON.stringify({url:location.origin+location.pathname,title:document.title.slice(0,200),text:t.slice($from,${from + limit}),
next:t.length>${from + limit}?${from + limit}:undefined,elements:out,moreElements:left||undefined});""")

    fun contains(host: String, text: String) = wrap(host,
        "return JSON.stringify({found:(document.body?document.body.innerText:'').toLowerCase().indexOf(${JSONObject.quote(text.lowercase())})>=0});")

    fun scroll(host: String, way: Int) = wrap(host,
        "window.scrollBy(0,$way*innerHeight*.85);return JSON.stringify({y:Math.round(scrollY),height:document.documentElement.scrollHeight,screen:innerHeight});")

    fun evaluate(host: String, code: String) = wrap(host,
        "var v=(0,eval)(${JSONObject.quote(code)});var s;try{s=typeof v==='string'?v:JSON.stringify(v)}catch(x){s=String(v)}return JSON.stringify({result:String(s).slice(0,12000)});")

    fun probe(host: String, ref: Int) = wrap(host, """
var e=pick($ref);if(!e)return JSON.stringify({gone:true});
var b=e.form&&e.form.querySelector('[type=submit],button:not([type=button])');
return JSON.stringify({name:name(e),secret:secret(e),submit:b?name(b):''});""")

    fun click(host: String, ref: Int, label: String) = wrap(host, """
var e=pick($ref);if(!e||name(e)!==${JSONObject.quote(label)})return JSON.stringify({gone:true});
if(e.disabled)return JSON.stringify({problem:'This button is disabled.'});
e.scrollIntoView({block:'center'});e.focus&&e.focus();
['pointerdown','mousedown','pointerup','mouseup'].forEach(function(k){e.dispatchEvent(new (/^p/.test(k)?PointerEvent:MouseEvent)(k,{bubbles:true,cancelable:true,view:window}))});
e.click();return JSON.stringify({ok:true});""")

    fun type(host: String, ref: Int, label: String, text: String, enter: Boolean) = wrap(host, """
var e=pick($ref),v=${JSONObject.quote(text)};if(!e||name(e)!==${JSONObject.quote(label)})return JSON.stringify({gone:true});
e.scrollIntoView({block:'center'});e.focus();
if(e.tagName==='SELECT'){var o=[].find.call(e.options,function(x){return tidy(x.text).toLowerCase()===v.toLowerCase()||x.value===v});
if(!o)return JSON.stringify({problem:'No such option. Options: '+[].map.call(e.options,function(x){return tidy(x.text)}).slice(0,30).join(', ')});e.value=o.value}
else if(e.isContentEditable){document.getSelection().selectAllChildren(e);document.execCommand('insertText',false,v)}
else if(/INPUT|TEXTAREA/.test(e.tagName)){Object.getOwnPropertyDescriptor(e.tagName==='INPUT'?HTMLInputElement.prototype:HTMLTextAreaElement.prototype,'value').set.call(e,v)}
else return JSON.stringify({problem:'This is not a text field.'});
e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));
if($enter){var go=e.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));
e.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));if(go&&e.form&&e.form.requestSubmit)e.form.requestSubmit()}
return JSON.stringify({ok:true});""")
}

@Composable
internal fun BrowserAskSheet(browser: AgentBrowser) {
    val question = browser.ask ?: return
    OrionSheet(question.title, { browser.answer(question, false) }) {
        Text(question.detail, style = OrionType.secondary)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
            PillButton("Not now", { browser.answer(question, false) })
            PillButton(question.yes, { browser.answer(question, true) }, style = PillStyle.Primary)
        }
    }
}
