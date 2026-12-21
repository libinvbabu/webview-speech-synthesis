# Implementation status

**Unreleased.** This project started from an empty repository. See the [prior-art review and contract](decisions.md) and the [latest verification runs](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml).

| Milestone | State |
|---|---|
| Document start, same-page demo, Kotlin/Java host API | Implemented, exercised on API 35 and physical API 37 |
| Secure boundary, FIFO, events, voice selection, cleanup | Implemented with [documented scope](compatibility.md) |
| Native engine | Offline Hindi confirmed on physical Google TTS. Offline eSpeak on an emulator. Earlier emulator Google TTS failures remain documented |
| AAR, APK, local Maven, minified consumer | [Local checks](verification.md) |
| Hosted CI | [Verify workflow](../.github/workflows/verify.yml) on pushes and pull requests |
| Additional hardware, TalkBack and OEM engines | Outstanding |
| Maven Central coordinates, signing and publication | Pending |

The sample speaks only after the host's Enable speech action and a subsequent page action. The same standalone HTML is the APK asset. Roll back by removing the install call and creating a fresh WebView. See [verification](verification.md) for evidence and open risks.
