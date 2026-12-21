# Changelog

## 0.1.0 · draft release notes · unreleased

Android hosts can enable a Web Speech synthesis subset for trusted WebView pages using local Android voices. This candidate supports API 23+ with the required WebKit features. Pause, resume, SSML, boundary events and background narration are outside this version. See the [compatibility matrix](docs/compatibility.md).

### Changes since the initial preview

* Same-document history remains usable after native cancellation. To migrate, use [`stop()` before Back and Forward](README.md#migration-for-back-and-forward) and forward actual client callbacks as usual.
* Native Stop and foreground withdrawal retire an unacknowledged queue before the first handshake can dispatch it.
* A bounded serial worker handles TTS startup, voice discovery, configuration, submission and disposal. Existing Java and Kotlin host signatures are unchanged.
* Local builds use version `0.1.0` with example group `local.example`. Remove the installation and create a fresh view to roll back. See [release preparation](docs/release.md).

### Initial preview

* Added a Kotlin and Java API for opt-in, origin-restricted WebView synthesis backed by Android TextToSpeech.
* Added the document-start script, a bounded FIFO, voice selection and foreground controls.
* Added the stock/enabled demo, local Maven build, minified Java consumer and verification suites.

No public artifacts or approved coordinates.
