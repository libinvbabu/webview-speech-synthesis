package dev.webview.speech

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Install on the UI thread before navigating. The host retains both WebView clients. */
object WebViewSpeechSynthesis {
    enum class Status { INSTALLED, ALREADY_INSTALLED, INVALID_ORIGINS, JAVASCRIPT_DISABLED, UNSUPPORTED, FAILED }
    class Installation internal constructor(val status: Status, val handle: Handle? = null)

    /** All calls must be made on the main thread. Close before destroying the view. */
    @MainThread
    interface Handle : AutoCloseable {
        /** True only for a visible, host-approved foreground session. Initially false. */
        fun setForeground(approved: Boolean)
        /** Forward WebViewClient.onPageStarted. Invalidates the document. Use stop() before history traversal. */
        fun onPageStarted()
        /** Forward WebViewClient.onPageCommitVisible for the new main document. */
        fun onPageCommitVisible()
        /** Cancel current and queued speech. Call before Back, Forward or possible same-document loads. */
        fun stop()
        /** Permanently remove this installation. Also call on renderer loss. */
        override fun close()
    }

    @JvmStatic
    @JvmOverloads
    @MainThread
    fun install(
        webView: WebView,
        allowedOrigins: Set<String>,
        allowNetworkVoices: Boolean = false
    ): Installation {
        val context = webView.context.applicationContext
        return attach(webView, allowedOrigins, allowNetworkVoices) {
            AndroidEngine(context, Handler(Looper.getMainLooper()))
        }
    }

    @JvmSynthetic
    internal fun attach(
        view: WebView,
        allowed: Set<String>,
        network: Boolean = false,
        factory: () -> Engine
    ): Installation {
        checkMain()
        if (view.getTag(R.id.wvs_installation) != null) return Installation(Status.ALREADY_INSTALLED)
        if (allowed.isEmpty()) return Installation(Status.INVALID_ORIGINS)
        val rules = allowed.map { origin(it) ?: return Installation(Status.INVALID_ORIGINS) }.toSet()
        if (!view.settings.javaScriptEnabled) return Installation(Status.JAVASCRIPT_DISABLED)
        val bridge = Bridge(view, rules, network, factory)
        return try {
            if (!bridge.register()) return Installation(Status.UNSUPPORTED)
            view.setTag(R.id.wvs_installation, bridge)
            Installation(Status.INSTALLED, bridge)
        } catch (_: Exception) {
            bridge.close()
            Installation(Status.FAILED)
        }
    }
}

private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "Main thread required" }

private const val CHANNEL = "__webviewSpeechV1"

private class Bridge(
    private val view: WebView,
    private val origins: Set<String>,
    network: Boolean,
    factory: () -> Engine
) : WebViewSpeechSynthesis.Handle, Output {
    private var closed = false
    private var listening = false
    private var script: ScriptHandler? = null
    private var approved = false
    private var committed = false
    // Until the first reply, only the renderer knows what is queued in this document.
    private var discardPending = false
    private var proxy: JavaScriptReplyProxy? = null
    private var document = ""
    private var token = ""
    private var lastId = 0L
    private var windowStart = 0L
    private var submissions = 0
    private val main = Handler(Looper.getMainLooper())
    private val speech = Speech(factory, Timer { ms, action ->
        val task = Runnable(action)
        main.postDelayed(task, ms)
        return@Timer { main.removeCallbacks(task) }
    }, this, network)

    fun register(): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return false
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return false
        val source = view.resources.openRawResource(R.raw.wvs_synthesis).bufferedReader().use { it.readText() }
        WebViewCompat.addWebMessageListener(view, CHANNEL, origins) { sender, message, sourceOrigin, mainFrame, reply ->
            if (closed || !committed || sender !== view || !mainFrame ||
                origin(sourceOrigin.toString().removeSuffix("/")) !in origins ||
                message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
            val command = Message.parse(message.data ?: return@addWebMessageListener) ?: return@addWebMessageListener
            receive(command, reply)
        }
        listening = true
        script = WebViewCompat.addDocumentStartJavaScript(view, source, origins)
        return true
    }

    private fun receive(message: Message, reply: JavaScriptReplyProxy) {
        if (message.op == "hello") {
            if (proxy == null) {
                proxy = reply
                document = message.doc
                lastId = 0
                reset("hello")
            }
            return
        }
        if (reply !== proxy || document != message.doc || token != message.token) return
        if (message.op == "leave") return onPageStarted()
        if (!approved) return
        when (message.op) {
            "cancel" -> speech.cancel()
            "speak" -> {
                val id = message.id ?: return
                if (id.toLong() <= lastId) return
                lastId = id.toLong()
                val now = SystemClock.elapsedRealtime()
                if (now - windowStart >= 1000) {
                    windowStart = now
                    submissions = 0
                }
                if (++submissions > 16) return event(id, "error", "not-allowed")
                val request = message.request() ?: return event(id, "error", "invalid-argument")
                if (request.text.length > MAX_TEXT) return event(id, "error", "text-too-long")
                speech.submit(request)
            }
        }
    }

    private fun send(type: String, body: JSONObject = JSONObject()) {
        val target = proxy ?: return
        body.put("v", 1).put("doc", document).put("token", token).put("type", type)
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
                target.postMessage(body.toString())
        }
        catch (_: RuntimeException) { disconnect() }
    }

    private fun reset(reason: String) {
        if (proxy == null) {
            if (!approved) discardPending = true
            return
        }
        val previous = token
        token = UUID.randomUUID().toString()
        val body = JSONObject().put("active", approved).put("previous", previous)
        if (discardPending) {
            body.put("discardPending", true)
            discardPending = false
        }
        send(reason, body)
        if (approved && proxy != null) speech.load()
    }

    override fun voices(list: List<Choice>, limit: Int) {
        val snapshot = JSONArray()
        for (choice in list) snapshot.put(JSONObject()
            .put("voiceURI", choice.id).put("name", choice.name).put("lang", choice.lang)
            .put("localService", choice.local).put("default", choice.default))
        send("voices", JSONObject().put("voices", snapshot).put("limit", limit))
    }

    override fun event(id: String, type: String, error: String?) =
        send(type, JSONObject().put("id", id).put("error", error))

    override fun setForeground(approved: Boolean) {
        checkMain()
        if (closed || this.approved == approved) return
        this.approved = approved
        if (!approved) speech.close()
        reset("reset")
    }

    override fun stop() {
        checkMain()
        if (closed) return
        speech.cancel()
        if (proxy == null) discardPending = true
        reset("reset")
    }

    private fun disconnect() {
        committed = false
        discardPending = false
        proxy = null
        document = ""
        token = ""
        speech.close()
    }

    override fun onPageStarted() {
        checkMain()
        if (closed) return
        send("close")
        disconnect()
    }

    override fun onPageCommitVisible() {
        checkMain()
        if (!closed) committed = true
    }

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        send("close")
        disconnect()
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) script?.remove()
        }
        if (listening) runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
                WebViewCompat.removeWebMessageListener(view, CHANNEL)
        }
        if (view.getTag(R.id.wvs_installation) === this) view.setTag(R.id.wvs_installation, null)
    }
}
