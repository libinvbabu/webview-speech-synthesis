# Historical verification for 3c5df6c

This earlier preview predates the 0.1.0 fixes. Results, commands and artifact paths below describe that revision. See [the current report](verification.md) for candidate evidence.

**Tested on a physical Android 17 phone and Android 15 emulators. Unreleased.** This report covers the local validation run on 2026-12-21 UTC. See [GitHub Actions](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml) for hosted results by commit. Binary outputs and raw logs stay in ignored build directories.

## Physical device · Google TTS

**Passed on vivo I2220, Android 17 (API 37)** over USB ADB. System WebView was `com.google.android.webview` 159.0.8154.107. The existing default speech engine was `com.google.android.tts` version `googletts.google-speech-apk_20261123.02_p0.1028560934` (210704080). The phone reported speaker output. The engine advertised 33 installed local voices across en-GB (7), en-IN (5), en-US (10), hi-IN (5), ml-IN (3) and ta-IN (3). The sample selected `hi-IN-language` with localService true. No change to engine, voice data or media volume.

The sample used **“अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय”**. The listener at the phone confirmed hearing the complete Hindi sentence twice clearly during the offline repeat. Android's playback records and the sample's event log provide separate evidence. [Sanitized device traces and test results](evidence/physical-google-tts.txt)

| Check | Observed result |
|---|---|
| Stock and enabled | Stock reported API absent at start. Enable speech loaded the same asset in a fresh view, detected the API at document start and listed five Hindi voices. Returning to Stock restored API absence. |
| FIFO | Queue two logged queued 1, queued 2, start 1, end 1, start 2, end 2. The offline repeat in a fresh view produced the same order. |
| Native Stop | After start 3, Stop produced interrupted 3 and canceled 4. No start for 4. |
| Background and resume | Sent Home during item 5 with 6 waiting. Reopened the same activity after five seconds. The voice list changed on revocation and again on resume. Item 5 was interrupted, 6 canceled. Neither restarted during the four-second observation window or before the next tap. |
| Page Cancel and retry | Cancel during 7 produced interrupted 7 and canceled 8. Retry about 200 ms later produced queued 9, start 9, end 9. |
| Offline output | Airplane mode was enabled temporarily. Wi-Fi was off and Android reported no active default network before, during and after both tracks. The two Google TTS AudioTracks ran for 3.537 s and 3.471 s, separated by 126 ms. Both ended before connectivity was restored. |
| Cleanup | Confirmed airplane mode off, Wi-Fi enabled and an active default network again. Removed the temporary test runner. The debug sample remains installed. |

### Physical instrumentation and reproduction

The first instrumentation APK inherited target SDK 23 and Android rejected it with `INSTALL_FAILED_DEPRECATED_SDK_VERSION`. Setting `testOptions.targetSdk = 36` in the [library build](../library/build.gradle.kts) fixed installation without bypassing Android's checks. The release AAR and sample APK SHA-256 values below remained unchanged.

```sh
adb devices -l
adb -d shell settings get secure tts_default_synth
adb -d shell dumpsys webviewupdate
adb -d shell dumpsys package com.google.android.tts
./gradlew :sample:assembleDebug :library:assembleDebugAndroidTest -PrealSpeech :library:assembleRelease
adb -d install --user 0 sample/build/outputs/apk/debug/sample-debug.apk
adb -d shell am start -W -n dev.webview.sample/.MainActivity
adb -d install --user 0 -t library/build/outputs/apk/androidTest/debug/library-debug-androidTest.apk
adb -d shell am instrument -w -r -e class dev.webview.speech.RealSpeechTest dev.webview.speech.test/androidx.test.runner.AndroidJUnitRunner
adb -d shell am instrument -w -r -e class dev.webview.speech.WebViewTest dev.webview.speech.test/androidx.test.runner.AndroidJUnitRunner
adb -d shell pm uninstall --user 0 dev.webview.speech.test
```

On this phone user 0 was the active user. The physical run passed **2/2 real Google TTS tests** (English start/completion and two-client stop isolation) and **14/14 WebView tests** with a controlled engine, including same-origin reload, history back, foreground revocation, renderer termination and activity recreation. These 16 are reruns of cases in the 44-test total below. The Hindi, lifecycle and cancellation checks in the table exercised the actual sample and Google TTS. Only the final Hindi queue repeat was isolated from the network. The earlier native smoke tests used local voices with connectivity available.

Observed the sample via ADB taps and its visible event list. The lifecycle run used `adb -d shell input keyevent KEYCODE_HOME` and `am start -W`, which reported a hot return to the existing activity. With explicit approval for this run, used `cmd connectivity airplane-mode enable` and restored the initial disabled state in a shell exit trap. Checked `cmd wifi status` and `dumpsys connectivity`. Filtered `dumpsys audio` to Google TTS speech track start and stop times. No phone audio was recorded. Local evidence is under `build/evidence/physical-*`. Private phone screenshots and raw logs are excluded from the handoff archive.

## Baseline and scope

The repository started empty with no baseline tests. Local builds used OpenJDK 17.0.19, Android SDK platform 36, build tools 35.0.0, adb 37.0.0 and Node 22.22.3. Emulator runs used an API 35 image in a read-only AVD and a separate temporary factory AVD.

## Project map

* [Native sources](../library/src/main/java/dev/webview/speech/WebViewSpeechSynthesis.kt) and [bundled JavaScript](../library/src/main/res/raw/wvs_synthesis.js) implement the library.
* [Sample host](../sample/src/main/java/dev/webview/sample/MainActivity.kt) and [standalone page](../sample/src/main/assets/index.html) demonstrate integration and rollback.
* [JVM](../library/src/test/java/dev/webview/speech/SpeechTest.kt), [Node](../tests/contract.test.mjs), [WebView](../library/src/androidTest/java/dev/webview/speech/WebViewTest.kt) and [real TTS](../library/src/smoke/java/dev/webview/speech/RealSpeechTest.kt) cover behavior. [Package checks](../tests/artifacts.py) exercise the [Java consumer](../consumer/build.gradle.kts).
* [CI](../.github/workflows/verify.yml), [library publication](../library/build.gradle.kts), [release notes](../CHANGELOG.md) and [security](../SECURITY.md) accompany the project.

## Commands and outcomes

The final local checks used the commands below with JDK 17, the Android SDK, the selected emulator serial and plain Gradle console output. [Build instructions](release.md) include setup and repeatable individual gates.

| Command | Observed outcome |
|---|---|
| `node --test tests/*.mjs` | 11 passed, no skips. Uses the actual raw AAR script source. |
| `./gradlew :library:testDebugUnitTest :library:lint :sample:lint :library:assembleRelease :sample:assembleDebug bundleLocalRepository :library:connectedDebugAndroidTest :sample:installDebug` | Successful. 17 JVM and the initial 12 WebView tests passed, no skips. Installed debug APK. |
| `./gradlew :library:connectedDebugAndroidTest :library:lint` | Expanded suite passed 14 of 14, including real renderer termination, recreation and history back navigation. |
| `./gradlew :library:lintRelease :sample:lintRelease :library:testReleaseUnitTest` | Successful. Same 17 JVM cases passed again. Debug and release lint each reported 0 errors, 7 library dependency or tool update notices, no sample warnings. |
| `./gradlew :library:connectedDebugAndroidTest -PrealSpeech -Pandroid.testInstrumentationRunnerArguments.class=dev.webview.speech.RealSpeechTest` | 2 passed with eSpeak, no skips. Earlier Google engine failures detailed below. |
| `./gradlew -p consumer clean assembleRelease` | Successful Java-only R8 build with resource shrinking and no custom keep rules. |
| `./gradlew -p consumer :dependencies --configuration releaseRuntimeClasspath` | Local example coordinates resolved with WebKit 1.14.0 and Kotlin stdlib 2.2.21 and their transitives. |
| `python3 tests/artifacts.py` | Passed. Maven and standalone AAR identical. Checked POM, sources, API docs, JS in AAR and both APKs, unchanged sample HTML and both merged manifests. |
| `adb shell am start -n dev.webview.sample/.MainActivity` | Stock, enabled, queue, Stop, delayed speech and rollback observed. |

**44 distinct passing checks** across Node, JVM, WebView and the final eSpeak suite. The release JVM rerun is excluded from that total. The initial JVM test compile exposed an internal Kotlin type through a public test class. Making the test class internal fixed compilation. The original engine stall led to a new pre-start timeout and a regression test. The same crashing AVD subsequently showed [synthesis-failed](evidence/engine-timeout.png) instead of staying queued for three minutes.

The raw local result files include `build/evidence/contract.tap`, `jvm.xml`, `webview.xml`, `real-engine.xml` and `consumer-dependencies.txt` under the same directory. Do not publish raw host logs. The [sanitized test list](evidence/results.txt) contains only names and outcomes.

## Emulator and desktop observations

Both emulators ran Android 15, API 35, arm64. System WebView package was `com.google.android.webview`. Real synthesis checks were run in airplane mode. No installed voices were downloaded by the app.

| WebView and engine | Observation |
|---|---|
| 149.0.7827.91 · updated Google TTS `googletts.google-speech-apk_20260524.00_p1.931347973` | [Stock](evidence/stock.png) saw no API. [Enabled](evidence/no-hindi.png) detected both globals early. Nine local en-US entries, no Hindi. Hindi returned language-unavailable. Real English submission accepted, then SIGILL in the engine process in libgoogle_speech_sbg_tts_jni.so. Direct native smoke timed out without a terminal callback. Nine deterministic WebView cases passed twice before suite expansion. |
| 124.0.6367.219 · factory Google TTS `googletts.google-speech-apk_20240319.00_p0.617183227` | No eligible installed local voices. Native smoke failed on the missing English prerequisite. Network fallback remained off. |
| 124.0.6367.219 · [F-Droid eSpeak 1.52.0 (22)](https://f-droid.org/en/packages/com.reecedunn.espeak/) | Separate offline test engine on the disposable AVD only. After its bundled data initialized, [133 locale entries](evidence/espeak-locales.txt), including hi, en-US and ml. Native English START then DONE. Stopping the first of two clients left the second to START and DONE. Final 14 WebView cases passed using deterministic probes. |

The final APK's first inline script detected the API after native enablement. [Hindi queue](evidence/hindi-queue.png) showed queued 1, queued 2, start 1, end 1, start 2, end 2. [Native Stop](evidence/stop.png) after start 3 produced interrupted 3 and canceled 4. [Delayed Malayalam](evidence/delayed.png) showed queued, start, end. Switching back to [Stock](evidence/rollback.png) restored API absence on the unchanged asset.

The emulator console recorded the two-utterance Hindi run with `adb emu screenrecord start --size 540x1212 --fps 12 --time-limit 24 <output.webm>` and `adb emu screenrecord stop`. The decoded emulator output contains two audible repetitions of “अब नीचे पशु देखलो, दस लीटर दूध देने वाली गाय”. This listening check is separate from the callback assertions. Local files are `build/evidence/hindi.webm` and `build/evidence/hindi.wav`. The audio was captured before final client ID prefix and sample presentation changes. Queue and Stop were repeated on the final APK. No assertion about physical speaker volume, pronunciation quality or real-device latency.

Desktop Chrome 159.0.8154.108 opened the same unmodified local HTML with a fresh headless profile, `--virtual-time-budget=4000 --dump-dom`. It reported API at document start and an empty initial inventory at capture. Chrome speech playback was not tested. No Android Chrome or OEM browser comparison. Startup overhead was not benchmarked.

## Outputs from this run

| File | Bytes | SHA-256 |
|---|---:|---|
| `library/build/outputs/aar/library-release.aar` | 53,140 | `83c565309b88535ea009cc9e2279133dfa0e7635c0cdd77b2696bfcc06a04b7b` |
| `sample/build/outputs/apk/debug/sample-debug.apk` | 1,390,902 | `4b3a0c1beb121fae017fa67927a0e9b63deea6f8bd44e19b8b8ef88c4de3826e` |
| `build/distributions/webview-speech-synthesis-local-maven.zip` | 353,204 | `9cebcd924fc2291e0ef9035c877a88ccacbe0665caf1af4fb6ad437f138018bb` |
| `consumer/build/outputs/apk/release/java-consumer-release-unsigned.apk` | 55,787 | `c85a7e41bf9ada2179952b0d8d2e789d38567b213fe8ec57ab27a0a4bc8b2fa1` |
| `sample/src/main/assets/index.html` | 6,663 | `bd9a1b99ce1b3dbde924c801b9ae68d49ed7132120e6a94c92ae323c86a8b350` |

These checksums identify the original local outputs. The local handoff includes `build/evidence/SHA256SUMS`. On a fresh build, `python3 tests/artifacts.py` reports the AAR and APK hashes. Debug signing and Maven metadata timestamps can change on a rebuild. The AAR has no native binaries or permissions. Both consumer manifests have only the narrow android.intent.action.TTS_SERVICE query and no uses-permission entries. AndroidX and Kotlin runtime sizes depend on the consuming app. No release was signed or published.

## 60-second hardware check

Prepare an actual device with current WebView and installed offline language data. Record API, provider version, engine package and version, installed languages and audio route. Turn on airplane mode and use a safe media volume.

| Time | Check |
|---|---|
| 0–10 s | Open Stock and note the first-script result. Enable speech and confirm the API and voice list. |
| 10–20 s | Select Hindi and tap Speak. Listen to the whole requested sentence. Check start then end. |
| 20–30 s | Queue two. Listen for ordering and absence of overlap or truncation. |
| 30–40 s | Queue again, tap native Stop mid-speech. Confirm silence, interrupted then canceled. Retry immediately. |
| 40–50 s | Try delayed Malayalam or English. Background the app during playback. Verify silence and no late restart. |
| 50–60 s | Reopen, switch to Stock and confirm the original API result. Note any errors and missing voices. |

Still outstanding are minimum API 23, other physical devices and OEM engines, a confirmed back-forward cache hit, TalkBack and Android Chrome. The JS suite simulates restoration. Back navigation and actual renderer termination with recreation passed on API 35 and API 37. One phone cannot establish behavior across providers. See [release steps](release.md).
