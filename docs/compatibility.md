# Compatibility matrix

Compared with the [Web Speech synthesis draft](https://webaudio.github.io/web-speech-api/#tts-section). This is an output-only subset. The page must be a trusted top-level HTTPS document, and both globals must be absent. An existing empty, partial or conflicting implementation is preserved, even if it never produces voices.

| Surface | Behavior |
|---|---|
| `new SpeechSynthesisUtterance(text)` | Real EventTarget. Optional text defaults to an empty string. Attributes are snapshotted at enqueue. Separate requests may reuse an object. |
| `text` | Plain text. Maximum is the lesser of 4,000 UTF-16 units and the engine limit. Longer input produces `text-too-long` without truncation. Empty text follows the engine's response. |
| `lang`, `voice` | Defaults are empty and null. Explicit voice from getVoices wins. Unknown or unavailable voice yields `voice-unavailable`. |
| `volume`, `rate`, `pitch` | Default 1 each. Ranges 0–1, 0.1–10 and 0.01–2. Android rejects zero pitch. Applied for each utterance. Unsupported values produce `invalid-argument`. Engine perception and clamping vary. |
| `speak(u)` | Synchronous undefined. Throws TypeError for a different object type. One active request and up to 31 waiting. Overflow or rate limiting produces `not-allowed`. |
| `cancel()` | Synchronous undefined. All items removed immediately. Microtask error delivery uses `interrupted` after start, otherwise `canceled`. Reentrant speak survives. |
| `pending`, `speaking` | Read-only. Pending includes requests awaiting start. Speaking runs from the reported start until terminal or cancellation. Both may be true. |
| `paused`, `pause()`, `resume()` | Read-only false. Methods absent. No replay simulation. Feature-test before use. |
| `getVoices()` | Synchronous array copy, initially empty. Frozen records with voiceURI, name, lang, localService, default. No global SpeechSynthesisVoice constructor. |
| `voiceschanged`, `onvoiceschanged` | Real event on a changed snapshot, including clearing voices on revocation. Reopen the session after changing engine data. |
| `start`, `end`, `error` | Real Events with property handlers and add/removeEventListener. The queue advances after success or error. No synthetic start on an engine completion without start. |
| Event detail | Original utterance, elapsedTime in seconds measured from observed start, error code on failure. charIndex and charLength are zero, name is empty. No specialized event constructors, trusted events or position tracking. |
| Other surfaces | No SSML processing, marks, word boundaries, pause events, background narration, recognition or full Web IDL property conversion. No change to Chrome's native API. |

## Cancellation boundary

Native `stop()` keeps foreground approval. After the handshake it rotates the session and cancels the batch when the renderer receives the reset. Before the first acknowledgement, the host cannot date individual page calls. A Stop or foreground revocation cancels **everything queued in that document when the first acknowledgement arrives**, including calls made after Stop but before delivery. Repeated early stops coalesce. Each retired item gets one `canceled` error. A replacement from an error handler can run under the new active token. A new document has its own boundary.

Page `cancel()` clears synchronously, including before the handshake. Later calls survive that page cancellation. A future timer that has yet to call `speak()` belongs to the site. The sample's Cancel button explicitly clears its timer. Native Stop cannot cancel site timers.

For host Back, Forward or possible fragment changes, [stop before traversal](../README.md#migration-for-back-and-forward). A surviving document keeps its voices. A full document change requires a fresh visible commit and handshake.

## Voice policy

The snapshot contains up to 512 distinct engine voices, ordered by stable IDs derived from language tag and engine voice name. Only installed entries are eligible. The default flag identifies the engine default if present. A filtered default does not promote another voice to default. IDs apply within an engine and can change when its data changes.

Without an explicit voice, use the requested BCP 47 locale, or the available engine default and then device locale if no language was specified. Prefer an exact tag, then the same language, excluding conflicting explicit scripts. Among equal matches prefer local, then default, then stable ID. Script subtags can be missing. Never fall through to an unrelated language. `setVoice` selects both locale and voice. A subsequent `setLanguage` could override it and is deliberately avoided.

## Failure behavior

* Missing languages or data produce `language-unavailable` or `voice-unavailable`. A missing engine or failed initialization produces `synthesis-unavailable`.
* Playback failures use `synthesis-failed`, `audio-hardware` or `network` when Android provides that distinction. A successful Android speak return only confirms submission.
* Initialization has a 10-second timeout, start 15 seconds and playback 180 seconds after start. Pending work is dropped before stopping the engine. After a stall, a new request creates a new binding. A 210-second JS watchdog covers lost replies. Timeouts depend on the main and renderer loops running.
* A missing visible-commit callback prevents the initial handshake. The script retries for about 15 seconds. The host must also forward navigation starts and revoke approval on pause to prevent stale playback. Closed or inactive sessions reject new speech with `not-allowed`. A destroyed document cannot receive events.
* Rejected invalid parameters and overflow may report errors before an older item completes. Pre-start cancellations are distinguished by the start event the page actually observed.

## Engine stalls

The JS API remains synchronous. Android provider calls run serially off the main looper. A start timeout includes time spent waiting for voice setup and submission. Cancellation invalidates the request even if the provider is busy. Once the final submission check has passed, Android may still accept speech before the queued stop reaches it. Neither a silence deadline nor forced termination of a blocked service is guaranteed. Each open or retiring binding reserves one of eight process-wide slots until shutdown returns. New attempts fail with `synthesis-unavailable` at capacity and can retry later.

## Troubleshooting

If the API is absent, check JavaScript, exact origin, install status and WebView feature support. Update System WebView and load a fresh document. If voices stay empty, confirm both host callbacks, approval and an enabled Android speech engine. In Android text-to-speech settings, try playback and install the desired offline language. Reload the WebView. For Hindi use hi-IN and allow a language-only hi match. For Malayalam use ml-IN. If playback hangs, try the same engine in system settings and check media volume, routing and airplane mode. Never assume the engine's default language matches the page.
