# Implementation status

**0.1.0 candidate · unreleased.** [Verification and evidence](verification.md) cover this candidate. The [previous physical-device results](verification-3c5df6c.md) cover the earlier preview only.

| Area | Status |
|---|---|
| Public API and same-page demo | Existing host signatures retained. [Migration for history](../README.md#migration-for-back-and-forward) required for hosts using the old preemptive invalidation advice |
| Same-document traversal | Real WebView regression for Back, Forward, replaceState, fragments and no-op navigation |
| Stop before first handshake | Controlled visible commit, cancellation and replacement tests on Android and Node |
| TTS worker | Bounded serial workers tested with blocking providers, offline emulator eSpeak and physical Google TTS |
| Local distribution | Version 0.1.0. AAR, sample APK, local Maven ZIP, minified Java consumer, checksums and opt-in signing rehearsal |
| Hosted CI | Both [push](https://github.com/libinvbabu/webview-speech-synthesis/actions/runs/50904377105) and [PR](https://github.com/libinvbabu/webview-speech-synthesis/actions/runs/50904445231) checks passed for d1032d8. See [PR #1](https://github.com/libinvbabu/webview-speech-synthesis/pull/1) for the latest checks |
| Hardware | [Physical Google TTS](verification.md#physical-google-tts-on-010) passed on API 37, including offline Hindi, Stop, retry and background/resume. API 23, an additional OEM engine, TalkBack and confirmed back-forward cache restoration remain outstanding |
| Central | HOLD pending namespace and maintainer verification, final validation, release signing and explicit approval |

Read the [design record](decisions.md), [security model](../SECURITY.md) and [release checklist](release.md). Roll back by removing the installation and recreating the WebView before loading the same page.
