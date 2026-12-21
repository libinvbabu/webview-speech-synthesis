# 0.1.0 candidate verification

**GO for code review. HOLD for public distribution.** The 0.1.0 candidate passed [physical Google TTS validation](#physical-google-tts-on-010), including listener-confirmed offline Hindi. API 23, an additional OEM engine and release authorization remain open. [Individual test results](evidence/0.1.0-tests.txt) · [Checksums and artifact paths](evidence/0.1.0-SHA256SUMS) · [Release procedure](release.md)

## Scope and baseline

Tested 2026-12-21 UTC on [candidate d1032d8](https://github.com/libinvbabu/webview-speech-synthesis/commit/d1032d809c47b5a1a6f5edd40bc3a9b8aab4fce2) from `fix/0.1.0-speech-lifecycle`. Both [push CI](https://github.com/libinvbabu/webview-speech-synthesis/actions/runs/50904377105) and [PR CI](https://github.com/libinvbabu/webview-speech-synthesis/actions/runs/50904445231) passed. See [PR #1](https://github.com/libinvbabu/webview-speech-synthesis/pull/1) for checks on subsequent revisions.

Remote main and the clean starting tree were both `3c5df6cfeef1f7d192ac669d013717316f22be23`. Initial `node --test tests/*.mjs` passed 11/11 and `./gradlew --offline :library:testDebugUnitTest --rerun-tasks` passed 17/17. No baseline suite failures. The [earlier physical run](verification-3c5df6c.md) covers only that preview.

Used OpenJDK 17.0.19, Gradle 8.13, SDK 36, build tools 35.0.0, Node 22.22.3, Python 3.9.6 and ADB 37.0.0. The initial run used an isolated Android 15 emulator. A subsequent USB run on Android 17 used the same sample APK.

## Regression evidence

### 1. Same-document history · 24b989b

The former preemptive `onPageStarted()` sent close, discarded the proxy and cleared the visible commit. A pushState entry retained the exact JS object. There was no replacement injection. Chromium first skipped entries created without activation, so the fixture now dispatches an Android tap and waits for a page click and native history availability. With the previous host sequence, Back reached the replaceState target and the voice count was **0 instead of 1**.

The [host contract](../library/src/main/java/dev/webview/speech/WebViewSpeechSynthesis.kt), [Kotlin and Java examples](../README.md#migration-for-back-and-forward), [sample](../sample/src/main/java/dev/webview/sample/MainActivity.kt) and [Java consumer](../consumer/src/main/java/dev/webview/consumer/ConsumerActivity.java) reserve permanent invalidation for document changes. Use `stop()` before a possible same-document traversal. No website changes or new grants. In [WebViewTest](../library/src/androidTest/java/dev/webview/speech/WebViewTest.kt), `sameDocumentBackForwardFragmentAndNoOpKeepSpeech` now preserves the voice snapshot and JS identity, retires the old queue, ignores a late completion and verifies a single start and end for each of five fresh requests. Real document Back, reload, denied pages and renderer loss also passed.

### 2. Native Stop before hello · 127d0aa

With the test host withholding visible commit, the page had two pending items but no native proxy. The old reset returned early. On release, `stopBeforeHelloCancelsBothAndAllowsFreshSpeech` saw **one stale submission instead of zero**. `revokeAndResumeBeforeHelloRetiresBatchBeforeErrorHandler` submitted the first old item instead of the replacement. Three control cases passed. The new [Node contract](../tests/contract.test.mjs) also failed against the old resource.

[Bridge](../library/src/main/java/dev/webview/speech/WebViewSpeechSynthesis.kt) now carries a document-scoped discard decision to hello. The [bundled JS](../library/src/main/res/raw/wvs_synthesis.js) retires the batch before pumping. Both failures are fixed. The repeated Stop case produced zero stale submissions, two canceled errors, an empty queue and one successful fresh request. `delayedHelloAndPageCancelHaveIndependentBoundaries`, `preHelloStopExpiresOnDocumentChange` and `stopWhileInitializingDoesNotDispatchOldWork` passed. See the [conservative cancellation rule](compatibility.md#cancellation-boundary).

### 3. Blocking provider calls · 8181ee5 and ede461b

To measure the original call path, the synchronous provider code was first extracted behind a test seam without changing its scheduling. The real Android looper probe `everyProviderOperationRunsOffMain` then recorded **create, discover, configure, speak, stop and shutdown on main**. This demonstrates exposure to blocking calls. No ANR was reported or induced.

[AndroidEngine](../library/src/main/java/dev/webview/speech/AndroidEngine.kt) now serializes service calls off main. [Speech](../library/src/main/java/dev/webview/speech/Speech.kt) checks asynchronous results against the binding and request. The same probe recorded zero provider operations on main. [WorkerTest](../library/src/androidTest/java/dev/webview/speech/WorkerTest.kt) exercises blocked constructor, discovery, configuration, submission, stop and shutdown with latches, UI sentinels and manually fired deadlines. It verifies bounded capacity and cleanup, 100 rapid replacements, timeout recovery and concurrent clients. [SpeechTest](../library/src/test/java/dev/webview/speech/SpeechTest.kt) rejects late submission failures. WebViewTest and [RealSpeechTest](../library/src/smoke/java/dev/webview/speech/RealSpeechTest.kt) exercise the revised contract. The second real client must reach the service before stopping the first.

## Final gates

| Suite or inspection | Passed | Failed | Skipped |
|---|---:|---:|---:|
| Node contract | 13 | 0 | 0 |
| JVM debug | 18 | 0 | 0 |
| JVM release, same 18 cases | 18 | 0 | 0 |
| Real WebView with controlled engine | 20 | 0 | 0 |
| Android worker with controlled provider | 9 | 0 | 0 |
| Opt-in eSpeak tests | 2 | 0 | 0 |
| **Distinct tests** | **62** | **0** | **0** |
| Three extra runs of 17 race and lifecycle cases | 51 | 0 | 0 |

Both variants passed lint with zero errors. Each library variant had seven version update warnings. The sample had none. Release AAR, sample APK, Maven ZIP and independent clean Java R8 build succeeded. Both merged app manifests had only the TTS service query and zero permissions. The minified consumer resolved `local.example:webview-speech-synthesis:0.1.0` exclusively from the local repository with WebKit 1.14.0 and Kotlin stdlib 2.2.21.

From the repository root, with the isolated emulator selected via ANDROID_SERIAL, the commands were

```sh
node --test tests/*.mjs
./gradlew --offline :library:testDebugUnitTest :library:testReleaseUnitTest :library:lint :sample:lint :library:lintRelease :sample:lintRelease
./gradlew --offline :library:assembleRelease :sample:assembleDebug bundleLocalRepository
./gradlew --offline -p consumer clean assembleRelease
./gradlew --offline -p consumer :dependencies --configuration releaseRuntimeClasspath
python3 tests/artifacts.py
./gradlew --offline :library:connectedDebugAndroidTest
./gradlew --offline :library:connectedDebugAndroidTest -PrealSpeech -Pandroid.testInstrumentationRunnerArguments.class=dev.webview.speech.RealSpeechTest
git diff --check
```

The repeated subset ran three consecutive times, failing immediately on any error.

```sh
./gradlew --offline :library:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.webview.speech.WorkerTest,dev.webview.speech.WebViewTest#sameDocumentBackForwardFragmentAndNoOpKeepSpeech,dev.webview.speech.WebViewTest#stopBeforeHelloCancelsBothAndAllowsFreshSpeech,dev.webview.speech.WebViewTest#revokeAndResumeBeforeHelloRetiresBatchBeforeErrorHandler,dev.webview.speech.WebViewTest#delayedHelloAndPageCancelHaveIndependentBoundaries,dev.webview.speech.WebViewTest#preHelloStopExpiresOnDocumentChange,dev.webview.speech.WebViewTest#stopWhileInitializingDoesNotDispatchOldWork,dev.webview.speech.WebViewTest#foregroundRevocationDuringInitialization,dev.webview.speech.WebViewTest#sameOriginReloadRejectsOldCommandsAndCallbacks
```

## Device matrix and sample

| Device | Provider and engine | Evidence |
|---|---|---|
| Android 15 API 35 arm64 emulator, sdk_gphone64_arm64 | com.google.android.webview 124.0.6367.219, [eSpeak](https://f-droid.org/packages/com.reecedunn.espeak/) 1.52.0 (22) | All Android suites above. Offline English progress and cross-client isolation passed. Sample Hindi events below |
| API 23 | No installed image or attached device | Outstanding. Run with a provider supporting both features. Check the unsupported fallback independently |
| Physical vivo I2220, Android 17 API 37 | com.google.android.webview 159.0.8154.107, com.google.android.tts 210704080 | 31/31 instrumentation reruns and the offline Hindi checklist passed |
| Additional OEM TTS engine | No second physical engine tested | Outstanding. Repeat the checklist and client-isolation tests |

### Physical Google TTS on 0.1.0

**Passed on vivo I2220 with Android 17 (API 37).** The [sanitized trace](evidence/0.1.0-physical-google-tts.txt) includes installed APK hashes, network checks, event order and Google TTS track timings. Both APKs matched the clean export of `d1032d8`. The phone used its existing speaker route, WebView 159.0.8154.107 and Google TTS `googletts.google-speech-apk_20261123.02_p0.1028560934` (210704080). The engine listed 33 installed local voices, including five Hindi voices.

Before network isolation, all **31 physical instrumentation tests passed** with zero failures or skips. The 20 WebView tests used a controlled engine, nine worker tests used controlled providers and two real Google TTS tests exercised English start/completion and two-client stop isolation. Their method names match the Android cases in the 62-test total, so these runs add no distinct tests.

With approval, temporarily enabled airplane mode over USB ADB. The first preflight still saw a default network and restored connectivity before sample playback. The test then waited for airplane mode on, Wi-Fi off and no active default network before creating a fresh enabled view. Checks during and after speech confirmed the same state. The sample selected `hi-IN-language` (local) for **“अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय”**.

| Sample action | Page events and Android observations |
|---|---|
| Stock and Enable speech | API absent at start in Stock. The same page detected the API at document start when enabled. |
| Queue two | Queued 1 and 2, then start 1, end 1, start 2, end 2. Google TTS tracks lasted 3.495 s and 3.474 s, separated by 52 ms. |
| Native Stop then immediate Retry | Item 3 started and was interrupted. Item 4 was canceled before start. Item 5 started and ended. The gap between tracks 3 and 5 was 78 ms. |
| Home during item 6 with 7 waiting | Item 6 was interrupted and 7 canceled. Voice changes accompanied revocation and resumption. After three seconds away, the same activity returned hot. Neither item restarted during the next five seconds. |
| Cleanup | Restored airplane mode off, Wi-Fi enabled and an active default network. Verified Google TTS was still the default. Stock restored API absence. Removed the temporary test package and left the 0.1.0 sample installed. |

**Listener confirmation.** The listener heard two clear Hindi readings, heard Stop cut off speech and Retry play, and confirmed that Home stopped playback without replay. The listener report is independent of Android's playback timestamps. Track gaps do not measure tap-to-audio latency. No audio was recorded. Raw screenshots, device identifiers and logs stay outside Git.

To reproduce on an authorized USB test device with user 0 active, use the following from the candidate source. Run the [hardware checklist](#60-second-hardware-check) in the sample, confirming the default engine and checking airplane mode, Wi-Fi and the default network separately. Restore the initial settings and remove only the temporary test runner after the checks.

```sh
adb devices -l
adb -d shell settings get secure tts_default_synth
adb -d shell dumpsys webviewupdate
adb -d shell dumpsys package com.google.android.tts
./gradlew :sample:assembleDebug :library:assembleDebugAndroidTest -PrealSpeech
adb -d install -r --user 0 sample/build/outputs/apk/debug/sample-debug.apk
adb -d install --user 0 -t library/build/outputs/apk/androidTest/debug/library-debug-androidTest.apk
for suite in WebViewTest WorkerTest RealSpeechTest; do
  adb -d shell am instrument -w -r -e class "dev.webview.speech.$suite" dev.webview.speech.test/androidx.test.runner.AndroidJUnitRunner
done
adb -d shell am start -W -n dev.webview.sample/.MainActivity
adb -d shell cmd connectivity airplane-mode
adb -d shell cmd wifi status
adb -d shell dumpsys connectivity | grep 'Active default network'
adb -d shell pm uninstall --user 0 dev.webview.speech.test
```

### Emulator sample

Installed the 0.1.0 debug APK with `adb install -r sample/build/outputs/apk/debug/sample-debug.apk`. The installed base APK SHA-256 matched the build. Used `adb shell am start -W -n dev.webview.sample/.MainActivity`, input taps, Home, a hot activity return and visible event history. Airplane mode was enabled on this disposable emulator, Wi-Fi disabled, with no active default network. The emulator ran without host audio. These observations establish callbacks and UI behavior only.

* Stock reported API absent. Enable speech detected it at document start. The sample selected the one local Hindi voice, `hi`, for “अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय”.
* Queue two produced queued 1, queued 2, start 1, end 1, start 2, end 2.
* Native Stop after start 3 produced interrupted 3 and canceled 4. Immediate Retry queued 5, then start 5 and end 5.
* Home after start 6 produced interrupted 6 and canceled 7. Voice changes surrounded revocation and resume. No replay during the five-second post-return observation. Stock restored API absence.

Raw logs and screenshots remain local under `build/rc/`. See `fifo.png`, `native-stop-retry.png`, `resume.png` and `rollback.png`. No claim about audible output, pronunciation or physical stop latency.

## Artifacts and release decision

The [SHA-256 manifest](evidence/0.1.0-SHA256SUMS) identifies the local run including the 63,221-byte AAR. Rebuilds may differ with debug certificates or generated documentation. The verifier matched both AARs, inspected POM dependencies and module file hashes, source files, API docs, JS, HTML and all 20 archive checksums. An older local publication remained in the build tree during testing and was excluded from the candidate ZIP.

A separate clean build with `WVS_GROUP=org.example.dryrun` and fixture developer metadata also passed clean consumer resolution. An isolated temporary GnuPG home and disposable key exercised `python3 tests/artifacts.py --sign "$WVS_SIGNING_FINGERPRINT"`. Five detached signatures verified locally. The default group with invalid signing input was rejected. No live release key, external staging, upload, tag or release. These checks do not establish Portal acceptance.

| Gate | Shortest remaining action |
|---|---|
| Local code review | GO. Review the changes and [integration migration](../README.md#migration-for-back-and-forward) |
| Candidate CI | Both runs passed on d1032d8. Recheck the exact revision before release |
| Minimum platform and additional engine | Run the checklist on API 23 and a further physical OEM engine. Verify audible cancellation, Hindi and client isolation |
| Central publication | HOLD. Verify publisher namespace and public developer identity, retest those coordinates, then obtain separate signing, Portal validation and release approval per [release checklist](release.md) |

A service blocked inside a call can delay silence and cleanup, and eight stuck bindings exhaust capacity. The approval and origin rules still require correct host callbacks. TalkBack, a confirmed back-forward cache hit and performance across devices remain unverified. Roll back by closing the handle and creating a fresh stock WebView.

## 60-second hardware check

Use an authorized foreground test device with installed offline Hindi and English data. Record API, WebView version, engine version, language data and audio route. Obtain permission before changing personal settings. Verify network isolation separately and restore prior state.

| Time | Check |
|---|---|
| 0–10 s | Compare Stock and Enable speech on the same HTML. Verify the early API result and select an installed local Hindi voice |
| 10–20 s | Speak the Hindi example. Listen and compare start and end |
| 20–30 s | Queue two. Confirm two complete non-overlapping readings |
| 30–40 s | Stop during the first item, confirm silence, interrupted and canceled, then Retry immediately |
| 40–50 s | Queue again, background after start and confirm silence |
| 50–60 s | Resume, check for no replay, then return to Stock. Record actual outcomes and restore settings |
