# Security and privacy

## Trust model

Opt in per WebView before navigation. Use a dedicated HTTPS origin containing only content your app trusts to speak. An allowed page, every third-party script it loads, any XSS and a same-origin frame acting through the parent can exercise the parent's authority. A JS gesture flag, hidden DOM element or payload origin provides no proof of native consent. This library cannot isolate scripts sharing the same principal. Do not enable it on arbitrary browsing, user-supplied HTML, untrusted redirects, or on an origin that also serves untrusted uploads.

Configure an explicit allowlist of ASCII HTTPS origins, DNS names or canonical dotted IPv4, with optional decimal ports 1–65535. HTTPS and :443 are equivalent. A subdomain, lookalike and different port are distinct. No wildcard, credentials, path (even /), trailing dot, query, fragment, opaque URL, IPv6 literal or Unicode hostname. Use trusted, canonical ASCII forms. Avoid granting a trusted base URL to arbitrary loadDataWithBaseURL content.

The library never enables JavaScript, swaps WebView clients, relaxes settings or intercepts navigation. For [local assets](https://developer.android.com/develop/ui/views/layout/webapps/load-local-content), use WebViewAssetLoader, block unwanted navigation, deny network loads when unnecessary and turn off file and content access. For remote content, enforce HTTPS, a restrictive CSP and normal certificate validation. The host controls these decisions.

## Enforcement

* The [AndroidX message listener](https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge) is registered before the document-start script with identical rules. No wildcard, Java object interface, late injection or code evaluation. Reserve the private name `__webviewSpeechV1` for this installation. An existing speech global causes the script to leave the page alone.
* Android checks the sender WebView, actual sourceOrigin, main-frame flag, committed state and string type on every message. Direct subframe messages are denied. Document-start injection is top-window only. A hello binds the first requesting [reply proxy](https://developer.android.com/reference/androidx/webkit/JavaScriptReplyProxy) and random document identity after commit. Each session receives a fresh native random token. Replies go only to that proxy. Old document, token and repeated sequence numbers are rejected. The token correlates work. It cannot defend against trusted-origin compromise.
* v1 accepts only hello, speak, cancel and leave. Voice discovery is sent by the native side on activation. Android reads a strict flat typed schema and rejects extra keys, duplicates, nested data, invalid numbers, incorrectly shaped IDs, unknown voices and invalid languages. Limit 32,768 UTF-16 units per inbound JSON message, 16 submissions per one-second native window per view, one native slot and a 32-item JS FIFO. Input text is bounded by the lower of 4,000 UTF-16 units and the engine maximum. The protocol contains no executable commands, SSML processing, files, URLs, arbitrary extras or Android method dispatch. Speech text is passed as a plain string. Trusted scripts can still consume CPU or memory by flooding WebView itself.
* The host must forward starts and visible commits and revoke approval before losing the foreground. Stop rotates authorization and clears work. Leaving the document or closing invalidates the binding. Close removes both registrations, shuts down owned TTS and makes already-injected code unable to reach native speech. Removing a script cannot remove JavaScript already evaluated, so navigate afresh for rollback.
* One TTS client per active installation, unique per-binding native ID prefixes, QUEUE_ADD and local cancellation. Engine queue scheduling and physical audio routing are shared device resources. Test nonstandard engines for isolation before allowing multiple views. UI and lifecycle calls must run on the main thread.

## Cancellation and provider isolation

For a possible same-document traversal, use `stop()` before moving and forward actual client callbacks. This cancels outstanding work without granting a document any new authority. A real start or leave still invalidates the binding. No history event, script-supplied URL, timer or finish callback confers access. Before a proxy exists, Stop and foreground revocation mark the current document's unacknowledged batch for disposal on hello. The flag expires on document invalidation.

All trust and lifecycle decisions stay on the main looper. Each TTS binding serializes service calls on an owned worker with a bounded queue. Stop invalidates the request immediately and rechecks occur after voice configuration. Close drops references to bridge callbacks. A service that blocks inside a call can still retain its request and delay actual audio termination and shutdown. A process permits eight open or retiring bindings. Additional attempts fail with `synthesis-unavailable` until capacity returns. Repeated cancellation coalesces queued stops. The library never kills the shared service.

## Data handling

No analytics, telemetry, text logs, microphone, storage or network permission in the library or sample. The manifest adds only [TTS service visibility](https://developer.android.com/reference/android/speech/tts/TextToSpeech). The page can inspect the filtered voice inventory, an additional fingerprinting surface. The bridge holds text in memory during processing. Normal WebView storage, the page, OS, crash tooling and engine have independent policies.

Android sends spoken text to the user's selected **third-party system TTS service**. Default selection excludes voices marked network-required or missing installed data. No automatic download, no hosted TTS API and no fallback to a network voice. Passing `allowNetworkVoices = true` explicitly permits installed voices marked network-required, which may send text off-device. The [local voice flag](https://developer.android.com/reference/android/speech/tts/Voice) is an engine declaration. It cannot guarantee privacy. The engine has its own permissions. For confidential data, approve the engine and validate its offline behavior independently.

## Reporting

Avoid public disclosure of sensitive material. Use private vulnerability reporting on the repository if enabled. Provide a minimal synthetic reproducer, provider versions, expected isolation and actual behavior. Do not attach credentials, user text, device identifiers or raw logs.
