# WebView Speech Synthesis for Android

[![Verify](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml/badge.svg?branch=main)](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml) · [Apache 2.0](LICENSE) · [Compatibility](docs/compatibility.md) · [Security](SECURITY.md)

Use `window.speechSynthesis` in Android WebView. The library connects a trusted page to Android’s `TextToSpeech` engine before the page’s first script runs. If your page already uses the supported Web Speech API calls, you only need to change the Android app.

**0.1.0 release candidate** · [Install from a local build](#add-the-library) · Not yet on Maven Central

[Try the demo](#try-the-demo) · [Android setup](#integrate-before-the-first-navigation) · [JavaScript](#page-example) · [Troubleshooting](#troubleshooting)

## Try the demo

The [sample app](sample/src/main/java/dev/webview/sample/MainActivity.kt) opens the [same HTML page](sample/src/main/assets/index.html) in two fresh WebViews. Compare the API available to the page at startup.

| Stock WebView | Speech enabled |
| :---: | :---: |
| <img src="docs/evidence/rollback.png" width="220" alt="Stock WebView reports API absent at start and disables Speak"> | <img src="docs/evidence/hindi-queue.png" width="220" alt="Enabled WebView lists a local Hindi voice and completes two requests in order"> |

*Screenshots from the [earlier emulator demo](docs/verification-3c5df6c.md). The [0.1.0 device test](docs/verification.md#physical-google-tts-on-010) confirmed audible Hindi playback offline with Google TTS.*

From the repository root, with JDK 17, Android SDK 36, Build Tools 35.0.0 and a connected device or emulator, run

```sh
./gradlew :sample:installDebug
adb shell am start -n dev.webview.sample/.MainActivity
```

1. Start in **Stock**, then tap **Enable speech**.
2. Choose Hindi, English or Malayalam with an installed voice. Tap **Queue two** to hear the same text twice.
3. Tap **Stop** during the first reading, then **Retry**. Tap **Stock** to return to the original behavior.

## Page example

Once the host has enabled speech, a page can read a search result aloud from a button click.

```html
<button type="button" id="speak">Read aloud</button>
<output id="status" aria-live="polite"></output>
<script>
  const button = document.getElementById("speak");
  const statusText = document.getElementById("status");
  const synth = window.speechSynthesis;

  if (typeof synth?.speak !== "function" ||
      typeof window.SpeechSynthesisUtterance !== "function") {
    button.disabled = true;
    statusText.textContent = "Speech unavailable";
  } else {
    button.onclick = () => {
      const utterance = new SpeechSynthesisUtterance("दस लीटर दूध देने वाली गाय");
      utterance.lang = "hi-IN";
      utterance.onstart = () => { statusText.textContent = "Speaking"; };
      utterance.onend = () => { statusText.textContent = "Done"; };
      utterance.onerror = event => { statusText.textContent = event.error; };
      synth.speak(utterance);
    };
  }
</script>
```

To offer a voice picker, read `synth.getVoices()` and refresh on `voiceschanged`. The list may start empty. Set `utterance.voice` to a returned voice before calling `speak()`. Available voices and pronunciation depend on the device’s speech engine.

## Add the library

You need control of the Android host, **Android API 23+**, and a WebView provider with both `WEB_MESSAGE_LISTENER` and `DOCUMENT_START_SCRIPT`. Check the installation result at runtime. The library only injects into the top-level page when both `speechSynthesis` and `SpeechSynthesisUtterance` are absent.

Build the local Maven repository with the default settings.

```sh
./gradlew bundleLocalRepository
```

Extract `build/distributions/webview-speech-synthesis-local-maven.zip` into `speech-repo/` at the root of the consuming Android project. Confirm that `speech-repo/local/example/` exists. The Gradle filter below restricts this module to that folder.

```kotlin
// settings.gradle.kts — merge into your existing repositories block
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
}
```

Gradle resolves the runtime dependencies. The AAR includes the script. If your app uses `WebViewAssetLoader` directly, add `implementation("androidx.webkit:webkit:1.14.0")`. For a standalone AAR, declare both that dependency and `org.jetbrains.kotlin:kotlin-stdlib:2.2.21` yourself.

## Integrate before the first navigation

> [!IMPORTANT]
> Allow only exact HTTPS origins you control. Every script on an allowed origin can request speech while the host grants access. Use a dedicated WebView, restrict navigation and keep untrusted uploads off that origin. Read the [trust model](SECURITY.md#trust-model) before enabling speech.

Use a fresh WebView on the main thread. Keep the handle in the Activity and forward callbacks from your existing `WebViewClient`.

- **Hosted page** — Declare `android.permission.INTERNET` in the app and replace the example origin below.
- **Bundled HTML** — Follow the [offline Kotlin sample](sample/src/main/java/dev/webview/sample/MainActivity.kt) using `WebViewAssetLoader` with network loads blocked.

### Kotlin

```kotlin
import android.webkit.WebView
import dev.webview.speech.WebViewSpeechSynthesis

// Activity field
private var speech: WebViewSpeechSynthesis.Handle? = null

// Inside the Activity, before the first load
private fun configureSpeech(webView: WebView) {
    webView.settings.apply {
        javaScriptEnabled = true
        allowFileAccess = false
        allowContentAccess = false
    }
    val result = WebViewSpeechSynthesis.install(
        webView,
        allowedOrigins = setOf("https://app.example.com") // No path or trailing slash
    )
    speech = result.handle
}
```

### Java

Use the same WebView settings and keep `speech` as a `WebViewSpeechSynthesis.Handle` field.

```java
// Inside the Activity, after configuring the WebView
WebViewSpeechSynthesis.Installation result = WebViewSpeechSynthesis.install(
    webView, java.util.Collections.singleton("https://app.example.com"));
speech = result.getHandle();
```

### Host checklist

Install the library and wire the callbacks **before** calling `loadUrl()`. Only `INSTALLED` returns a handle. If the result is `UNSUPPORTED`, keep the stock WebView and offer a text fallback. Speech starts disabled.

| When | Host action |
| --- | --- |
| Main frame starts loading | Forward `WebViewClient.onPageStarted` to `speech?.onPageStarted()`. |
| New page becomes visible | Forward `onPageCommitVisible` to `speech?.onPageCommitVisible()`. The bridge waits for this callback. |
| User enables speech while the view is visible and resumed | Call `speech?.setForeground(true)`. |
| Before pause, hiding the view or switching tabs | Call `speech?.setForeground(false)`. Reapprove on resume only if consent still applies. |
| User presses Stop | Call `speech?.stop()` to clear playback and keep approval. |
| Renderer loss or teardown | Call `speech?.close()` before destroying the view. Clear the handle and create a fresh view for recovery. |

See the full [Kotlin Activity](sample/src/main/java/dev/webview/sample/MainActivity.kt) and [Java consumer](consumer/src/main/java/dev/webview/consumer/ConsumerActivity.java) for callback signatures, cleanup and renderer handling.

### Migration for Back and Forward

Call `stop()` before Back, Forward, `goBackOrForward()` or a fragment change. Calling `onPageStarted()` preemptively can disable speech for a single-page app that keeps the same document. Continue forwarding real navigation callbacks.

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

## Supported features and limits

| Feature | Behavior in 0.1.0 |
| --- | --- |
| Speech output | Plain text, language, voice, rate, pitch and volume. Up to 4,000 UTF-16 units per request, or the engine limit if lower. |
| Queue | `speak()`, `cancel()`, `pending` and `speaking`. Up to 32 items and 16 native submissions per second per view. |
| Events | `start`, `end`, `error` and `voiceschanged`. |
| Outside this version | Speech recognition, pause and resume, SSML, word boundaries and background narration. |

**Voice privacy**

By default the library selects installed voices marked local by the engine. Android passes the text to the selected TTS service, which has its own permissions. The local flag alone cannot guarantee privacy. Enabling `allowNetworkVoices = true` permits voices that may send text off-device. See [data handling](SECURITY.md#data-handling).

**Cancellation**

A native Stop before the first handshake clears the whole unacknowledged queue. Cancel page timers separately. A busy provider may delay silence or shutdown. See [cancellation behavior](docs/compatibility.md#cancellation-boundary) and [engine limits](docs/compatibility.md#engine-stalls).

## Troubleshooting

| Symptom | First check |
| --- | --- |
| API missing | Inspect `result.status`, JavaScript settings, exact origin and WebView feature support. Install before the first navigation. |
| Empty voices | Check foreground approval and both navigation callbacks. Wait for `voiceschanged` and verify installed voice data. |
| `language-unavailable` | Install offline data for the requested language in Android TTS settings and reload. |
| `not-allowed` after Back | Check [history handling](#migration-for-back-and-forward), foreground approval and queue limits. |

See the [compatibility matrix](docs/compatibility.md) for error codes, voice selection and timeouts.

## The story behind this project

In 2020, I was building a feature for farmers in India. I wanted them to hear their search results read aloud in Hindi. It worked in Chrome. I opened the same page inside our Android app, and WebView went silent.

On December 10, 2020, I [left a comment on Chromium issue #40417848](https://issues.chromium.org/issues/40417848#comment58).

> Any update on this? We are keen to implement this feature in webview.

Five months later, another developer [wished the issue a happy sixth birthday](https://issues.chromium.org/issues/40417848#comment62).

By December 2026, even *my comment* was six years old.

That’s when I decided to stop waiting. With the help of AI, I built this library so the same JavaScript could use Android’s speech engine. With the phone in airplane mode, the sample app [read the Hindi search result aloud](docs/verification.md#physical-google-tts-on-010). Twice.

Hopefully, the next developer who finds that thread won’t have to wait six years.

## Verification and contributing

The [verification report](docs/verification.md) covers an API 35 emulator with eSpeak and a physical API 37 phone with Google TTS. API 23 and a second physical TTS engine still need validation.

[Build and test](docs/release.md) · [Design decisions](docs/decisions.md) · [Chromium issue 40417848](https://issues.chromium.org/issues/40417848) · [Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md) · [License](LICENSE)
