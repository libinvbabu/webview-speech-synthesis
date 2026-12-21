package dev.webview.speech

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TestHost : Activity() {
    lateinit var root: LinearLayout
    val cleanup = mutableListOf<() -> Unit>()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        root = LinearLayout(this)
        setContentView(root)
    }
    override fun onDestroy() {
        cleanup.forEach { it() }
        super.onDestroy()
    }
}

private const val SITE = "https://appassets.androidplatform.net"
private const val PAGE = """<!doctype html><head><script>
window.early = typeof speechSynthesis === "object" && typeof SpeechSynthesisUtterance === "function";
window.trace = [];
function say(text='hello') {
  const u = new SpeechSynthesisUtterance(text);
  u.lang = 'en-US';
  u.onstart = () => trace.push('start');
  u.onend = () => trace.push('end');
  u.onerror = e => trace.push(e.error);
  speechSynthesis.speak(u);
}
</script></head><body>Test</body>"""

private class Probe : Engine {
    lateinit var ready: (List<Choice>?, Int) -> Unit
    lateinit var emit: (String, Progress) -> Unit
    val calls = CopyOnWriteArrayList<Pair<String, Request>>()
    @Volatile var stops = 0
    @Volatile var closed = false
    override fun open(ready: (List<Choice>?, Int) -> Unit, progress: (String, Progress) -> Unit) {
        this.ready = ready
        emit = progress
    }
    fun initialize() = ready(listOf(Choice("urn:android-tts:en", "English", "en-US", true, true)), 4000)
    override fun speak(nativeId: String, request: Request, choice: Choice, submitted: (String?) -> Unit) {
        calls += nativeId to request
        submitted(null)
    }
    override fun stop() { stops++ }
    override fun close() { closed = true }
}

@RunWith(AndroidJUnit4::class)
class WebViewTest {
    private lateinit var host: ActivityScenario<TestHost>
    private val engines = CopyOnWriteArrayList<Probe>()
    private val rules = setOf(SITE)
    private class Page(val view: WebView, val handle: WebViewSpeechSynthesis.Handle) {
        @Volatile var holdCommit = false
        @Volatile var commits = 0
        @Volatile var lost = false
    }

    @Before fun setup() { host = ActivityScenario.launch(TestHost::class.java) }
    @After fun tearDown() { host.close() }
    private fun ui(block: (TestHost) -> Unit) { host.onActivity { block(it) } }

    private fun open(
        url: String = SITE, approve: Boolean = true, preload: String? = null, holdCommit: Boolean = false
    ): Page {
        lateinit var page: Page
        ui { activity ->
            val view = WebView(activity)
            activity.root.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
            view.settings.javaScriptEnabled = true
            if (preload != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(view, preload, rules)
            val result = WebViewSpeechSynthesis.attach(view, rules) {
                Probe().also { engines.add(it) }
            }
            assertEquals(WebViewSpeechSynthesis.Status.INSTALLED, result.status)
            val handle = result.handle!!
            page = Page(view, handle).also { it.holdCommit = holdCommit }
            activity.cleanup += {
                if (!page.lost) {
                    handle.close()
                    activity.root.removeView(view)
                    view.destroy()
                }
            }
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val html = when (request.url.path) {
                        "/redirect" -> """<script>location.replace('https://other.test/')</script>"""
                        "/child" -> """<script>
                            const port = window.__webviewSpeechV1;
                            port.postMessage(JSON.stringify({v:1, op:'hello', doc:'1'.repeat(32)}));
                            port.onmessage = () => parent.answered = true;
                            parent.child = !('speechSynthesis' in window);
                        </script>"""
                        else -> PAGE
                    }
                    return WebResourceResponse("text/html", "utf-8", html.byteInputStream())
                }
                override fun onPageStarted(view: WebView, url: String?, icon: Bitmap?) = handle.onPageStarted()
                override fun onPageCommitVisible(view: WebView, url: String?) {
                    if (!page.holdCommit) handle.onPageCommitVisible()
                    page.commits++
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    handle.close()
                    activity.root.removeView(view)
                    view.destroy()
                    page.lost = true
                    return true
                }
            }
            handle.setForeground(approve)
            view.loadUrl(url)
        }
        waitFor("commit") { page.commits > 0 }
        return page
    }

    private fun js(page: Page, expression: String): String {
        val latch = CountDownLatch(1)
        var value = ""
        ui { page.view.evaluateJavascript(expression) { value = it; latch.countDown() } }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return value
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!condition()) {
            if (SystemClock.elapsedRealtime() - start > 7000) fail("Timed out waiting for $label")
            SystemClock.sleep(40)
        }
    }
    private fun engine(index: Int = 0): Probe {
        waitFor("engine $index") { engines.size > index }
        return engines[index]
    }
    private fun ready(page: Page, index: Int = 0): Probe {
        val probe = engine(index)
        ui { probe.initialize() }
        waitFor("voices") { js(page, "speechSynthesis.getVoices().length") == "1" }
        return probe
    }

    @Test fun earlyDetectionUnicodeAndFifo() {
        val page = open()
        assertEquals("true", js(page, "early"))
        js(page, """say("quotes '\"\n😀 अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय മലയാളം"); say('two')""")
        val probe = ready(page)
        waitFor("first") { probe.calls.size == 1 }
        assertEquals("quotes '\"\n😀 अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय മലയാളം", probe.calls.first().second.text)
        ui { probe.emit("1", Progress.START); probe.emit("1", Progress.DONE) }
        waitFor("second") { probe.calls.size == 2 }
        ui { probe.emit("1", Progress.DONE); probe.emit("2", Progress.START); probe.emit("2", Progress.DONE) }
        waitFor("end") { js(page, "trace.join()") == "\"start,end,start,end\"" }
    }

    @Test fun deniedOriginsLookalikesPortAndRedirect() {
        for (url in listOf("https://other.test/", "$SITE.evil.test/", "$SITE:8443/", "$SITE/redirect")) {
            val page = open(url)
            waitFor("denied page") { js(page, "window.early === false && !('__webviewSpeechV1' in window)") == "true" }
            ui { page.handle.close() }
        }
        assertTrue(engines.isEmpty())
    }

    @Test fun existingPartialApiAndSubframeAreInert() {
        val page = open(preload = "if (top===window) window.speechSynthesis={existing:true}")
        assertEquals("true", js(page, "speechSynthesis.existing && !('SpeechSynthesisUtterance' in window)"))
        js(page, """const f=document.createElement('iframe'); f.src='/child'; document.body.append(f)""")
        waitFor("child") { js(page, "window.child") == "true" }
        SystemClock.sleep(300)
        assertEquals("true", js(page, "!window.answered"))
        assertTrue(engines.isEmpty())
    }

    @Test fun malformedOversizedSpoofedAndReplayedMessages() {
        val page = open(preload = """
            window.speechSynthesis = {};
            const p=window.__webviewSpeechV1;
            p.onmessage=e=>{const m=JSON.parse(e.data); if(m.type==='hello') window.key=m.token};
            window.doc='a'.repeat(32);
        """)
        js(page, """p.postMessage(JSON.stringify({v:1,op:'hello',doc}))""")
        val probe = engine()
        ui { probe.initialize() }
        waitFor("handshake") { js(page, "!!window.key") == "true" }
        js(page, """
            window.valid={v:1,op:'speak',doc,token:key,id:'10',lang:'en-US',text:'ok',voice:'',rate:1,pitch:1,volume:1};
            p.postMessage('{'); p.postMessage('['.repeat(32000));
            for (const change of [{token:'bad'}, {doc:'b'.repeat(32)}, {op:'eval'}, {v:2},
              {text:'x'.repeat(33000)}, {id:'1',rate:'1'}, {id:'2',volume:-1}, {id:'3',pitch:9},
              {id:'4',voice:'file:///tmp'}, {id:'5',text:'x'.repeat(4001)}, {id:'6',lang:'invalid!'},
              {id:'7',text:{}}, {id:'8',rate:NaN}, {id:'9',url:'https://evil.test'}])
                p.postMessage(JSON.stringify({...valid,...change}));
            p.postMessage(JSON.stringify(valid)); p.postMessage(JSON.stringify(valid));
        """)
        waitFor("valid control") { probe.calls.size == 1 }
        assertEquals("10", probe.calls.single().second.id)
        ui { probe.emit("1", Progress.DONE) }
        js(page, "p.postMessage(JSON.stringify(valid))")
        SystemClock.sleep(200)
        assertEquals(1, probe.calls.size)
    }

    @Test fun burstIsBoundedBeforeVoiceResolution() {
        val page = open(preload = """
            const port = window.__webviewSpeechV1;
            window.errors=[];
            port.addEventListener('message', e => {
                const m = JSON.parse(e.data);
                if (m.type==='hello') window.session=m;
                if (m.type==='error') errors.push(m.error);
            });
        """)
        val probe = ready(page)
        js(page, """
            for (let i = 1; i <= 17; i++) port.postMessage(JSON.stringify({
                v:1, op:'speak', doc:session.doc, token:session.token, id:String(i),
                text:'sample', lang:'en-US', voice:'urn:android-tts:unknown', rate:1, pitch:1, volume:1
            }));
        """)
        waitFor("burst replies") { js(page, "errors.length") == "17" }
        assertEquals("true", js(page, "errors.slice(0,16).every(e=>e==='voice-unavailable') && errors[16]==='not-allowed'"))
        assertTrue(probe.calls.isEmpty())
    }

    @Test fun hostApprovalStopRevocationAndClose() {
        val page = open(approve = false)
        js(page, "say()")
        waitFor("blocked") { js(page, "trace.join()") == "\"not-allowed\"" }
        assertTrue(engines.isEmpty())
        ui { page.handle.setForeground(true) }
        val probe = ready(page)
        js(page, "say(); say()")
        waitFor("playing") { probe.calls.size == 1 }
        ui { probe.emit("1", Progress.START) }
        waitFor("start") { js(page, "speechSynthesis.speaking") == "true" }
        ui { page.handle.stop() }
        waitFor("stop") { js(page, "trace.join()") == "\"not-allowed,start,interrupted,canceled\"" }
        assertEquals(1, probe.stops)
        ui { page.handle.setForeground(false); page.handle.close(); page.handle.close() }
        js(page, "say()")
        waitFor("closed") { js(page, "trace.length") == "5" }
        assertEquals(1, probe.calls.size)
        assertTrue(probe.closed)
    }

    @Test fun sameOriginReloadRejectsOldCommandsAndCallbacks() {
        val page = open(preload = """
            const channel=window.__webviewSpeechV1;
            channel.addEventListener('message', e=>{const m=JSON.parse(e.data); if(m.type==='hello') window.session=m});
        """)
        val first = ready(page)
        js(page, "window.name=JSON.stringify(session); say(); say()")
        waitFor("speaking") { first.calls.size == 1 }
        ui { first.emit("1", Progress.START) }
        waitFor("started") { js(page, "speechSynthesis.speaking") == "true" }
        ui { page.view.reload() }
        val next = ready(page, 1)
        assertTrue(first.closed)
        assertEquals(1, first.stops)
        ui { first.emit("1", Progress.DONE) }
        assertEquals("true", js(page, "JSON.parse(window.name).token !== session.token"))
        js(page, """
            const old=JSON.parse(window.name);
            channel.postMessage(JSON.stringify({v:1,op:'speak',token:old.token,doc:old.doc,
              id:'77',text:'old',lang:'en-US',rate:1,pitch:1,volume:1,voice:''}));
            say('new');
        """)
        waitFor("new request") { next.calls.isNotEmpty() }
        assertEquals("new", next.calls.single().second.text)
        assertEquals(1, first.calls.size)
        assertEquals("0", js(page, "trace.length"))
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun rendererLossStopsSpeechAndAllowsRecreation() {
        val page = open()
        val active = ready(page)
        js(page, "say();say()")
        waitFor("first") { active.calls.size == 1 }
        ui {
            active.emit("1", Progress.START)
            assertTrue(requireNotNull(page.view.webViewRenderProcess).terminate())
        }
        waitFor("renderer callback") { page.lost }
        assertTrue(active.closed)
        assertEquals(1, active.stops)
        ui { active.emit("1", Progress.DONE) }
        val replacement = open()
        val next = ready(replacement, 1)
        assertTrue(next.calls.isEmpty())
        assertEquals(1, active.calls.size)
    }

    // Chromium can skip entries created without user activation during native Back.
    private fun activate(page: Page) {
        js(page, "window.tapped=false; addEventListener('click',()=>{tapped=true},{once:true})")
        ui {
            val time = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(time, time, action, 50f, 50f, 0)
                page.view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        waitFor("user activation") { js(page, "window.tapped") == "true" }
    }

    @Test fun sameDocumentBackForwardFragmentAndNoOpKeepSpeech() {
        val page = open()
        val probe = ready(page)
        activate(page)
        js(page, """
            window.survivor = speechSynthesis;
            window.moves = 0;
            addEventListener('popstate', () => moves++);
            history.pushState({}, '', '/one');
            history.replaceState({}, '', '/edited');
            history.pushState({}, '', '/two');
            say('old'); say('waiting')
        """)
        waitFor("first") { probe.calls.size == 1 }
        ui { probe.emit("1", Progress.START) }
        waitFor("started") { js(page, "speechSynthesis.speaking") == "true" }

        fun traverse(back: Boolean, target: String, n: Int) {
            waitFor("native history for $target") {
                var canMove = false
                ui { canMove = if (back) page.view.canGoBack() else page.view.canGoForward() }
                canMove
            }
            ui {
                page.handle.stop()
                if (back) page.view.goBack() else page.view.goForward()
            }
            waitFor(target) { js(page, "location.pathname+location.hash") == "\"$target\"" }
            assertEquals("true", js(page, "window.survivor===speechSynthesis && moves >= $n"))
        }
        fun verifyFresh(n: Int) {
            assertEquals("1", js(page, "speechSynthesis.getVoices().length"))
            js(page, "say('fresh$n')")
            waitFor("fresh $n") { probe.calls.size == n + 1 }
            assertEquals("fresh$n", probe.calls.last().second.text)
            ui {
                val id = probe.calls.last().first
                probe.emit(id, Progress.START)
                probe.emit(id, Progress.DONE)
                probe.emit(id, Progress.DONE)
            }
            val expected = "start,interrupted,canceled" + ",start,end".repeat(n)
            waitFor("single completion $n") { js(page, "trace.join()") == "\"$expected\"" }
        }
        traverse(true, "/edited", 1)
        ui { probe.emit("1", Progress.DONE) }
        waitFor("old retired") { js(page, "trace.join()") == "\"start,interrupted,canceled\"" }
        assertEquals(1, probe.stops)
        verifyFresh(1)
        traverse(false, "/two", 2)
        verifyFresh(2)
        activate(page)
        js(page, "location.hash='part'")
        waitFor("fragment") { js(page, "location.hash") == "\"#part\"" }
        traverse(true, "/two", 3)
        verifyFresh(3)
        traverse(false, "/two#part", 4)
        verifyFresh(4)
        ui {
            assertFalse(page.view.canGoForward())
            page.handle.stop()
            page.view.goForward()
        }
        assertEquals("true", js(page, "window.survivor===speechSynthesis"))
        verifyFresh(5)
        assertFalse(probe.closed)
        assertEquals(1, engines.size)
    }

    @Test fun backNavigationReestablishesSpeechWithoutReplayingOldWork() {
        val page = open()
        val first = ready(page)
        js(page, "say(); say()")
        waitFor("first") { first.calls.size == 1 }
        ui {
            page.handle.onPageStarted()
            page.view.loadUrl("$SITE/second")
        }
        val second = ready(page, 1)
        ui {
            assertTrue(page.view.canGoBack())
            page.handle.stop()
            page.view.goBack()
        }
        val restored = ready(page, 2)
        assertTrue(first.closed && second.closed)
        assertTrue(restored.calls.isEmpty())
        js(page, "say('after back')")
        waitFor("new speech") { restored.calls.isNotEmpty() }
        assertEquals("after back", restored.calls.single().second.text)
        assertEquals(1, first.calls.size)
    }

    @Test fun navigationToDeniedPageStopsAndDiscardsBothItems() {
        val page = open()
        val probe = ready(page)
        js(page, "say(); say()")
        waitFor("first") { probe.calls.size == 1 }
        ui { probe.emit("1", Progress.START) }
        waitFor("started") { js(page, "speechSynthesis.speaking") == "true" }
        ui { page.view.loadUrl("https://other.test/") }
        waitFor("denied") { page.commits > 1 && js(page, "early") == "false" }
        ui { probe.emit("1", Progress.DONE) }
        assertTrue(probe.closed)
        assertEquals(1, probe.stops)
        assertEquals(1, probe.calls.size)
        assertEquals(1, engines.size)
    }

    private fun heldQueue(replace: Boolean = false): Page {
        val page = open(holdCommit = true)
        js(page, """
            const a = new SpeechSynthesisUtterance('first');
            a.onerror = e => { trace.push('first:'+e.error); if ($replace) say('replacement'); };
            speechSynthesis.speak(a);
            say('second')
        """)
        assertEquals("true", js(page, "speechSynthesis.pending && !speechSynthesis.speaking"))
        assertTrue(engines.isEmpty())
        return page
    }

    private fun finishOnlyFresh(page: Page, probe: Probe, text: String, prefix: String) {
        waitFor("fresh submission") { probe.calls.isNotEmpty() }
        val (id, request) = probe.calls.single()
        assertEquals(text, request.text)
        ui { probe.emit(id, Progress.START); probe.emit(id, Progress.DONE); probe.emit(id, Progress.ERROR) }
        waitFor("fresh completed once") {
            js(page, "trace.join()") == "\"$prefix,start,end\"" &&
                js(page, "speechSynthesis.pending || speechSynthesis.speaking") == "false"
        }
        assertEquals(1, probe.calls.size)
    }

    @Test fun stopBeforeHelloCancelsBothAndAllowsFreshSpeech() {
        val page = heldQueue()
        ui { page.handle.stop(); page.handle.stop(); page.handle.onPageCommitVisible() }
        val probe = ready(page)
        waitFor("first hello processed") { probe.calls.isNotEmpty() || js(page, "trace.length") == "2" }
        assertEquals("submissions before fresh request", 0, probe.calls.size)
        assertEquals("\"first:canceled,canceled\"", js(page, "trace.join()"))
        assertEquals("false", js(page, "speechSynthesis.pending || speechSynthesis.speaking"))
        js(page, "say('fresh')")
        finishOnlyFresh(page, probe, "fresh", "first:canceled,canceled")
    }

    @Test fun revokeAndResumeBeforeHelloRetiresBatchBeforeErrorHandler() {
        val page = heldQueue(replace = true)
        ui { page.handle.setForeground(false); page.handle.setForeground(true) }
        // Even a call made between native cancellation and the first ack is part of that batch.
        js(page, "say('ambiguous')")
        ui { page.handle.onPageCommitVisible() }
        finishOnlyFresh(page, ready(page), "replacement", "first:canceled,canceled,canceled")
    }

    @Test fun delayedHelloAndPageCancelHaveIndependentBoundaries() {
        val page = heldQueue()
        js(page, "speechSynthesis.cancel(); say('kept')")
        ui { page.handle.onPageCommitVisible() }
        finishOnlyFresh(page, ready(page), "kept", "first:canceled,canceled")
    }

    @Test fun preHelloStopExpiresOnDocumentChange() {
        val page = heldQueue()
        ui {
            page.handle.stop()
            // Also hold the next commit so its first request precedes hello.
            page.view.loadUrl("$SITE/new")
        }
        waitFor("new document") { page.commits == 2 }
        js(page, "say('new')")
        ui { page.handle.onPageCommitVisible() }
        val probe = ready(page)
        waitFor("new submission") { probe.calls.isNotEmpty() }
        assertEquals("new", probe.calls.single().second.text)
    }

    @Test fun stopWhileInitializingDoesNotDispatchOldWork() {
        val page = open()
        val probe = engine()
        js(page, "say(); say()")
        ui { page.handle.stop() }
        waitFor("both canceled") { js(page, "trace.join()") == "\"canceled,canceled\"" }
        ui { probe.initialize() }
        js(page, "say('fresh')")
        finishOnlyFresh(page, probe, "fresh", "canceled,canceled")
    }

    @Test fun foregroundRevocationDuringInitialization() {
        val page = open()
        val probe = engine()
        js(page, "say(); say()")
        ui { page.handle.setForeground(false); probe.initialize() }
        waitFor("canceled") { js(page, "trace.join()") == "\"canceled,canceled\"" }
        assertTrue(probe.closed && probe.calls.isEmpty())
        ui { page.handle.setForeground(true) }
        val replacement = ready(page, 1)
        assertTrue(replacement.calls.isEmpty())
    }

    @Test fun teardownDuringInitAndActivityRecreation() {
        val page = open()
        val first = engine()
        js(page, "say();say()")
        host.recreate()
        assertTrue(first.closed)
        ui { first.initialize() }
        assertTrue(first.calls.isEmpty())
        val newPage = open()
        val next = ready(newPage, 1)
        js(newPage, "say()")
        waitFor("recreated") { next.calls.size == 1 }
    }

    @Test fun twoViewsCancelIndependently() {
        val a = open()
        val one = ready(a)
        val b = open()
        val two = ready(b, 1)
        js(a, "say('A')")
        js(b, "say('B')")
        waitFor("two") { one.calls.size == 1 && two.calls.size == 1 }
        js(a, "speechSynthesis.cancel()")
        waitFor("cancel") { one.stops == 1 }
        assertEquals(0, two.stops)
        ui { one.emit("1", Progress.DONE); two.emit("1", Progress.DONE) }
        waitFor("independent") { js(b, "trace.join()") == "\"end\"" }
        assertEquals("\"canceled\"", js(a, "trace.join()"))
    }

    @Test fun repeatInstallAndFreshStockRollback() {
        val page = open()
        val probe = ready(page)
        ui {
            assertEquals(WebViewSpeechSynthesis.Status.ALREADY_INSTALLED,
                WebViewSpeechSynthesis.install(page.view, rules).status)
            page.handle.close()
            page.view.reload()
        }
        waitFor("stock") { page.commits > 1 && js(page, "early") == "false" }
        assertTrue(probe.closed)
        ui {
            assertEquals(WebViewSpeechSynthesis.Status.INVALID_ORIGINS,
                WebViewSpeechSynthesis.install(page.view, emptySet()).status)
            page.view.settings.javaScriptEnabled = false
            assertEquals(WebViewSpeechSynthesis.Status.JAVASCRIPT_DISABLED,
                WebViewSpeechSynthesis.install(page.view, rules).status)
            assertFalse(page.view.settings.javaScriptEnabled)
        }
    }
}
