# WebView Speech Synthesis for Android

Let a trusted page call `window.speechSynthesis.speak()` in an Android WebView. The host installs a document-start script backed by Android TextToSpeech. A page that already uses the supported Web Speech API needs no edits, imports, backend or key.

**0.1.0 candidate · local builds only.** No public Maven Central artifact is available. Android API 23+ with a WebView provider supporting both WebKit features below. You must control the Android host. A website alone cannot change another app's WebView. [Chromium's WebView delegate](https://chromium.googlesource.com/chromium/src/+/refs/heads/main/android_webview/lib/aw_main_delegate.cc) currently disables speech synthesis. Chrome and even partial existing implementations are left alone.

[Compatibility](docs/compatibility.md) · [Security and privacy](SECURITY.md) · [Evidence](docs/verification.md) · [Design and prior art](docs/decisions.md) · [Build and release](docs/release.md)

## Try the same page twice

With JDK 17, SDK platform 36, build tools 35.0.0 and a connected test device, run

```sh
./gradlew :sample:installDebug
adb shell am start -n dev.webview.sample/.MainActivity
```

Start in **Stock**, then tap **Enable speech**. Each button opens a fresh WebView at exactly the same URL. The badge records what the first inline script saw. Select a language and voice, then use **Speak**, **Queue two** or **Speak after 2 s**. The last option simulates an asynchronous result with no microphone. **Cancel** also clears the page timer. Native **Stop** stops current and queued speech. Use **Stock** again to roll back.

The [standalone HTML](sample/src/main/assets/index.html) is the actual APK asset. To compare in desktop Chrome, run `python3 -m http.server 8080 --bind 127.0.0.1 --directory sample/src/main/assets` and open [localhost](http://127.0.0.1:8080/). The browser chooses its own engine and privacy policy. Do not use sensitive text.

## Add the library

Run `./gradlew bundleLocalRepository` here. Extract `build/distributions/webview-speech-synthesis-local-maven.zip` into a directory called `speech-repo` at your app's root. Add this repository alongside Google and Maven Central in your existing settings. These are example **local** coordinates.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri("speech-repo") } }
            filter { includeModule("local.example", "webview-speech-synthesis") }
        }
        google()
        mavenCentral()
    }
}
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("local.example:webview-speech-synthesis:0.1.0")
    // Needed if your own code uses WebViewAssetLoader as shown below.
    implementation("androidx.webkit:webkit:1.14.0")
}
```

The POM supplies Kotlin stdlib and AndroidX WebKit. No copied JavaScript, consumer keep-all rule or asset generation step. If using `library/build/outputs/aar/library-release.aar` directly, also declare `androidx.webkit:webkit:1.14.0` and `org.jetbrains.kotlin:kotlin-stdlib:2.2.21`. An app directly using WebViewAssetLoader should declare WebKit on its compile classpath.

## Integrate before the first navigation

Reserve one WebView for content you trust completely. Configure JavaScript yourself. Forward the following events from **your existing client** on the main thread. The example assumes a new view and your own page at `src/main/assets/index.html`. The [sample Activity](sample/src/main/java/dev/webview/sample/MainActivity.kt) shows the full lifecycle and navigation policy.

```kotlin
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import dev.webview.speech.WebViewSpeechSynthesis

// In the Activity, after creating a fresh WebView.
webView.settings.javaScriptEnabled = true
webView.settings.allowFileAccess = false
webView.settings.allowContentAccess = false
webView.settings.blockNetworkLoads = true // bundled content only
val loader = WebViewAssetLoader.Builder()
    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
    .build()
val installation = WebViewSpeechSynthesis.install(
    webView = webView,
    allowedOrigins = setOf("https://appassets.androidplatform.net")
)
val speech = installation.handle   // retain as an Activity field
if (speech == null) {
    // Inspect installation.status and show a stock-mode fallback.
}

webView.webViewClient = object : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
        loader.shouldInterceptRequest(request.url)

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        speech?.onPageStarted()
    }
    override fun onPageCommitVisible(view: WebView, url: String?) {
        speech?.onPageCommitVisible()
    }
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        speech?.close()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
        return true  // recreate a fresh WebView before further navigation
    }
}
// After a native user action while resumed, approve this foreground session.
speech?.setForeground(true)
webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
```

For your own HTTPS site, omit the asset loader, its request handler and the bundled-only network block. Declare the host app's internet permission and substitute your site's exact origin and page URL. Do not include a trailing slash in an origin.

### Java

```java
import dev.webview.speech.WebViewSpeechSynthesis;
import java.util.Collections;

webView.getSettings().setJavaScriptEnabled(true);
WebViewSpeechSynthesis.Installation result = WebViewSpeechSynthesis.install(
    webView, Collections.singleton("https://appassets.androidplatform.net"));
WebViewSpeechSynthesis.Handle speech = result.getHandle();
if (speech != null) {
    // Wire the same lifecycle callbacks before loading content.
    speech.setForeground(true); // only after host approval while resumed
} else {
    showStatus(result.getStatus().name());
}
```

The [independent Java consumer](consumer/src/main/java/dev/webview/consumer/ConsumerActivity.java) compiles the lifecycle callbacks against the Maven artifact with R8 and resource shrinking.

### Host checklist

* Inspect `INSTALLED`, `ALREADY_INSTALLED`, `INVALID_ORIGINS`, `JAVASCRIPT_DISABLED`, `UNSUPPORTED` or `FAILED`. Only the first returns a handle. Keep it. Check feature availability through the install result, independently of Android version. Both `WEB_MESSAGE_LISTENER` and `DOCUMENT_START_SCRIPT` are required.
* Forward actual main-frame `onPageStarted()` and `onPageCommitVisible()`. A finish callback cannot authorize speech. Before a known full reload you can also invalidate immediately via `speech?.onPageStarted()`. See the history migration below.
* Approval defaults off. Call `setForeground(true)` only while visible and authorized. Call `setForeground(false)` before pausing, hiding or switching away. Reapprove on resume only if the original consent still applies. This lets a delayed read-back run while the approved page stays visible.
* Use `stop()` to cancel speech without revoking future calls. To disable speech permanently call `close()` before removing or destroying the WebView, also on renderer loss. Closing twice is safe. Remove installation from the host and navigate afresh or make a new view for stock behavior.
* An origin trusts **all** its scripts and paths. See [the security model](SECURITY.md) before using network content.

### Migration for Back and Forward

Replace the previous preemptive `onPageStarted()` call before history moves with `stop()`. Do this for fragment changes and any navigation that could leave the current document alive. The same rule applies to Forward and `goBackOrForward`. Continue forwarding **both** real WebViewClient callbacks. The sample creates fresh views and needs no history handler. The page needs no changes.

```kotlin
if (webView.canGoBack()) {
    speech?.stop()
    webView.goBack()
}
```

```java
if (webView.canGoForward()) {
    if (speech != null) speech.stop();
    webView.goForward();
}
```

Stop cancels the old queue and keeps a surviving document usable, even if traversal is interrupted. An actual document start invalidates the old binding. Only a native visible commit permits a new handshake.

### Stop and provider delays

A native Stop before the first handshake cancels the whole unacknowledged batch, including requests queued before the reply arrives. Submit a replacement from the cancellation handler or after the handshake. Site timers remain under page control. See [cancellation details](docs/compatibility.md#cancellation-boundary).

Android TTS calls run on a serial worker per binding. Keep host callbacks on the main thread. Stop and close retire work immediately. An engine already executing a call can delay physical silence or resource cleanup. Up to eight simultaneous bindings can be active or awaiting shutdown per process.

## Page example

```js
function showStatus(message) {
  document.getElementById('status').textContent = message;
}
document.getElementById('speak').onclick = () => {
  const u = new SpeechSynthesisUtterance("अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय");
  u.lang = "hi-IN";
  u.onstart = () => showStatus("Speaking");
  u.onend = () => showStatus("Done");
  u.onerror = e => showStatus(e.error);
  window.speechSynthesis.speak(u);
};
```

Allow for an empty initial `getVoices()`. Listen for `voiceschanged` and match by language or voiceURI. Offline voices are required by default. See [language troubleshooting](docs/compatibility.md#troubleshooting). Pause, resume, SSML and word boundaries are outside this version's scope.

[Apache-2.0](LICENSE) · [Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md)
