# Implementation status

**0.1.0 candidate · unreleased.** [Verification and evidence](verification.md) cover this candidate. The [previous physical-device results](verification-3c5df6c.md) cover the earlier preview only.

| Area | Status |
|---|---|
| Public API and same-page demo | Existing host signatures retained. [Migration for history](../README.md#migration-for-back-and-forward) required for hosts using the old preemptive invalidation advice |
| Same-document traversal | Real WebView regression for Back, Forward, replaceState, fragments and no-op navigation |
| Stop before first handshake | Controlled visible commit, cancellation and replacement tests on Android and Node |
| TTS worker | Serial, bounded per binding. Main looper and timeout tests with blocking providers, plus offline emulator eSpeak smoke tests |
| Local distribution | Version 0.1.0. AAR, sample APK, local Maven ZIP, minified Java consumer, checksums and opt-in signing rehearsal |
| Hosted CI | [Workflow](../.github/workflows/verify.yml) covers debug and release, lint, JS, consumer, WebView and worker tests. Exact candidate run pending |
| Hardware | API 23, physical Google TTS and another OEM engine need candidate validation. TalkBack and confirmed back-forward cache restoration remain untested |
| Central | HOLD pending namespace and maintainer verification, final validation, release signing and explicit approval |

Read the [design record](decisions.md), [security model](../SECURITY.md) and [release checklist](release.md). Roll back by removing the installation and recreating the WebView before loading the same page.
