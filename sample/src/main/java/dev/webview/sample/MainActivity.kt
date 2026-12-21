package dev.webview.sample

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.view.WindowInsetsController
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import dev.webview.speech.WebViewSpeechSynthesis

private const val ORIGIN = "https://appassets.androidplatform.net"
private const val PAGE = "$ORIGIN/assets/index.html"

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var stock: Button
    private lateinit var enable: Button
    private lateinit var stop: Button
    private var page: WebView? = null
    private var handle: WebViewSpeechSynthesis.Handle? = null
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.rgb(246, 247, 242))
        }
        val bar = LinearLayout(this)
        fun control(label: Int, weight: Float, action: () -> Unit) = Button(this).apply {
            setText(label)
            isAllCaps = false
            textSize = 14f
            setOnClickListener { action() }
            bar.addView(this, LinearLayout.LayoutParams(0, -2, weight))
        }
        stock = control(R.string.stock, 1f) { load(false) }
        enable = control(R.string.enabled, 1.75f) { load(true) }
        stop = control(R.string.stop, 1f) { handle?.stop() }
        root.addView(bar)
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) {
            val darkIcons = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(darkIcons, darkIcons)
        }
        load(false)
    }

    @SuppressLint("SetJavaScriptEnabled") // Bundled HTTPS page only. Explicit host choice.
    private fun load(enabled: Boolean) {
        dispose()
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        val view = WebView(this)
        page = view
        root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        val installation = if (enabled) WebViewSpeechSynthesis.install(view, setOf(ORIGIN)) else null
        val session = installation?.handle
        handle = session
        if (installation != null && session == null) {
            Toast.makeText(this, installation.status.name, Toast.LENGTH_LONG).show()
        }
        stock.isSelected = session == null
        enable.isSelected = session != null
        stop.isEnabled = session != null
        for (button in listOf(stock, enable)) {
            button.setTextColor(if (button.isSelected) Color.WHITE else Color.rgb(21, 56, 47))
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (button.isSelected) Color.rgb(19, 87, 70) else Color.rgb(224, 230, 224)
            )
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assets.shouldInterceptRequest(request.url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.toString() != PAGE
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                session?.onPageStarted()
            }
            override fun onPageCommitVisible(view: WebView, url: String?) {
                session?.onPageCommitVisible()
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (page === view) dispose()
                return true
            }
        }
        session?.setForeground(resumed)
        // Always a fresh view. For history on a live one, call session?.stop()
        // before goBack/goForward and leave document invalidation to the client.
        view.loadUrl(PAGE)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        handle?.setForeground(true)
    }

    override fun onPause() {
        resumed = false
        handle?.setForeground(false)
        super.onPause()
    }

    private fun dispose() {
        handle?.close()
        handle = null
        page?.let { root.removeView(it); it.destroy() }
        page = null
        stop.isEnabled = false
    }

    override fun onDestroy() {
        dispose()
        super.onDestroy()
    }
}
