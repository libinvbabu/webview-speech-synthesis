# Design record

## Starting point and reuse

Empty main, no inherited license or build. Apache-2.0 for original work. [Chromium's WebView delegate](https://chromium.googlesource.com/chromium/src/+/refs/heads/main/android_webview/lib/aw_main_delegate.cc) still appends kDisableSpeechSynthesisAPI. [40417848](https://issues.chromium.org/issues/40417848) required sign-in during review. No inference about issue status. Probe both globals on every document.

Public source review before implementation (repository push dates are activity signals only, all four unarchived). Searches of GitHub and Maven Central surfaced no equivalent maintained native AAR to consumer-test. Independent implementation, no code or assets reused.

| Project | Relevant approach | Limit and licensing |
|---|---|---|
| [web_view_tts](https://github.com/rohitsangwan01/web_view_tts/blob/main/assets/android_tts.js) · 2022-08-26 | Packages a Flutter bridge with voice loading | Async speak, stub listener, placeholder voice and state. MIT |
| [Lalilo Android](https://github.com/JohnTheodore/lalilo-android/tree/main/app/src/main/java/com/lalilo/app) · 2026-05-02 | Early injection in an education app | Wildcard, JS interface, text logging, US locale and queue flush. README says MIT, no root LICENSE found |
| [Novel-readerKt](https://github.com/Parasgaming122/Novel-readerKt/blob/main/docs/TTS_ENGINE.md) · 2026-08-03 | EventTarget, app-specific media and background coordination | Reinstalls over other implementations, single active utterance. README explicitly leaves license unspecified |
| [FreeKiosk 1.2.19](https://sourceforge.net/projects/freekiosk.mirror/files/v1.2.19/) · [source](https://github.com/RushB-fr/freekiosk/blob/main/src/components/WebViewComponent.tsx) · 2026-12-21 | React Native messages and voice discovery | Empty voices can trigger replacement, single pending slot during load. MIT |

## Contract and expected traces before coding

Follow the [Web Speech draft](https://webaudio.github.io/web-speech-api/#tts-section) subset. JS owns a single FIFO because pending and cancel must update synchronously. Native accepts one identified request, never flushes on ordinary speak. All transitions run on the main looper, including posted [progress callbacks](https://developer.android.com/reference/android/speech/tts/UtteranceProgressListener). Use a per-view [TTS](https://developer.android.com/reference/android/speech/tts/TextToSpeech) client.

* speak(A), speak(B) → pending true → start A (speaking and pending) → end A (pending only) → start B (speaking only) → end B (idle).
* cancel during A → idle immediately → interrupted A, canceled B. Before start both are canceled. A new C from either handler survives.
* Failure or timeout A → error A → next request. Repeated objects get distinct IDs. Ignore late completions.
* First synchronous voices snapshot [] → voiceschanged on changed contents. Keep either existing global untouched.
* Host revocation, navigation, renderer loss or close → invalidate identity, stop. Only a new live authorized session may speak.

Use [WebKit origin-restricted messaging](https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge) and [document start](https://developer.android.com/reference/androidx/webkit/WebViewCompat). Host forwards main-frame lifecycle, no client replacement. API 23 provides page commit visibility and modern TTS progress and voice APIs. WebView version is a separate capability check. Build with JDK 17, Gradle 8.13, AGP 8.13.2, Kotlin 2.2.21, SDK 36 and stable AndroidX WebKit 1.14.0.

## 0.1.0 decisions after the 3c5df6c review

### History traversal

The old guide advised invalidation before Back. A real WebView retained the same JS object across a pushState traversal and never reinjected the closed bridge. Use the existing Stop operation to rotate the session and interrupt the old batch before traversing. The original trusted document, proxy and visible commit remain valid if the document survives. Actual [main-frame starts](https://developer.android.com/reference/android/webkit/WebViewClient#onPageStarted(android.webkit.WebView,%20java.lang.String,%20android.graphics.Bitmap)) and leave messages still invalidate the old binding. A different page must pass the original native gates. No JS history listener, timer, URL comparison or new host API is required.

### First acknowledgement

Before a proxy exists the native side cannot see the renderer's FIFO. One document-scoped flag survives Stop and foreground transitions. The next hello carries a discard instruction. The renderer removes the entire batch before activating the new token and pumping. Error handlers run in a microtask after activation, so a new request is independent. An ordinary delayed handshake preserves the batch. Invalidation forgets the flag. A local page cancel has a precise synchronous boundary.

### Blocking providers

The original callback posted discovery to the UI thread. Construction, configuration and submission could also block that thread, preventing even timeouts. The replacement keeps AndroidEngine callbacks on main and places every TTS call behind a serial executor for that binding. A provider can call back synchronously during construction. Queueing discovery behind construction handles that case. A volatile request ID guards queued work and is checked again after setup. Speech also validates binding and request identity on asynchronous results. Old events cannot finish a replacement.

An eight-permit process limit bounds stalled clients while leaving capacity for independent views and retries. A four-entry worker queue accommodates initialization or discovery, one replaceable request and a coalesced stop. Close clears pending tasks and orders shutdown after necessary cancellation. A stuck call holds its permit. No UI wait, interruption of another app's TTS, or guarantee that the service can be preempted. Idle worker threads expire after ten seconds.
