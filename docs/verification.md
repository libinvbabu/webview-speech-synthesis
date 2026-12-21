# 0.1.0 candidate verification

**GO for local code review. HOLD for public distribution.** Both regressions and the blocking-call risk have deterministic coverage. A physical run of this revision, additional device coverage, exact-commit hosted CI and release authorization remain open. [Individual test results](evidence/0.1.0-tests.txt) · [Checksums and artifact paths](evidence/0.1.0-SHA256SUMS) · [Release procedure](release.md)

## Scope and baseline

Tested 2026-12-21 UTC on branch `fix/0.1.0-speech-lifecycle`. Use `git rev-parse HEAD` to identify this checkout. Remote main and the clean starting tree were both `3c5df6cfeef1f7d192ac669d013717316f22be23`. Initial `node --test tests/*.mjs` passed 11/11 and `./gradlew --offline :library:testDebugUnitTest --rerun-tasks` passed 17/17. No baseline suite failures. The [passing Actions run](https://github.com/libinvbabu/webview-speech-synthesis/actions/runs/50895098021) and [physical Google TTS evidence](verification-3c5df6c.md) apply **only to 3c5df6c**. No feature-branch push or PR. The [updated workflow](../.github/workflows/verify.yml) requires its own run on this candidate.

Used OpenJDK 17.0.19, Gradle 8.13, SDK 36, build tools 35.0.0, Node 22.22.3, Python 3.9.6 and ADB 37.0.0. ADB initially listed no devices. A dedicated offline Android 15 emulator was created for this run. No personal device settings were changed.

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
| Physical Google TTS and additional OEM engine | No physical device attached for this revision | Outstanding. The earlier vivo I2220 Android 17 listening result cannot validate this worker or APK |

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
| Exact candidate CI | Authorize a feature branch push and require a green [Verify run](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml) on that SHA |
| Minimum platform and physical validation | Run the checklist below on API 23, Google TTS hardware and an additional OEM engine. Check audible cancellation, Hindi, latency and two-client isolation |
| Central publication | HOLD. Verify publisher namespace and public developer identity, retest those coordinates, then obtain separate signing, Portal validation and release approval per [release checklist](release.md) |

A service blocked inside a call can delay silence and cleanup, and eight stuck bindings exhaust capacity. The approval and origin rules still require correct host callbacks. TalkBack, a confirmed back-forward cache hit and physical output on this candidate remain unverified. Roll back by closing the handle and creating a fresh stock WebView.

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
