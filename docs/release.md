# Building, testing and release preparation

The Gradle wrapper is pinned to 8.13 with [Gradle's checksum](https://gradle.org/release-checksums/). Use JDK 17, Android SDK platform 36, build tools 35.0.0, Node 22, Python 3 and platform tools. Set JAVA_HOME and ANDROID_HOME or use Android Studio's local SDK configuration. The Kotlin DSL build pins dependencies in [the catalog](../gradle/libs.versions.toml).

## Local verification

Run from the repository root. Select a dedicated device with ANDROID_SERIAL when more than one is attached. The WebView suite requires a provider supporting both features. It fails if the supported-provider gate cannot run.

```sh
node --test tests/*.mjs
./gradlew :library:testDebugUnitTest :library:lint :sample:lint :library:assembleRelease :sample:assembleDebug bundleLocalRepository
./gradlew :library:lintRelease :sample:lintRelease :library:testReleaseUnitTest
./gradlew -p consumer clean assembleRelease
./gradlew -p consumer :dependencies --configuration releaseRuntimeClasspath
python3 tests/artifacts.py
./gradlew :library:connectedDebugAndroidTest
./gradlew :sample:installDebug
adb shell am start -n dev.webview.sample/.MainActivity
```

For the opt-in real engine suite, select an offline TTS engine with installed English data. Use a foreground test device at safe listening volume. This run speaks public test phrases. Save connected test reports before rerunning because AGP replaces the previous results.

```sh
./gradlew :library:connectedDebugAndroidTest -PrealSpeech -Pandroid.testInstrumentationRunnerArguments.class=dev.webview.speech.RealSpeechTest
```

The default connected tests exercise real WebViews with a controllable engine. No TTS provider downloads occur. The [workflow](../.github/workflows/verify.yml) runs deterministic checks with a read-only repository token and no release credentials.

## Local Maven installation

`./gradlew :library:publishReleasePublicationToLocalTestRepository` writes only to `build/repo`. The root `bundleLocalRepository` task also creates the transferable [folder-based repository](https://developer.android.com/build/publish-library/upload-library) ZIP. The Java-only consumer resolves the coordinates exclusively from that directory. It has no project dependency, JS assets, host keep rules or build-time script generator. For a local application follow [the integration example](../README.md#add-the-library).

## Before a public release

1. Complete [the hardware checklist](verification.md#60-second-hardware-check) and test an additional OEM engine and the minimum supported platform. Review any stop or voice-isolation issues. Check that the [Verify workflow](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml) has passed on the exact candidate commit.
2. Confirm an owned, verified Central namespace and authorized maintainer metadata. Replace `local.example` and `0.1.0-local` in the publication and test consumer, and update the POM and README with the approved identifiers. Confirm licensing, changelog, SCM URLs and actual sources.
3. Rebuild and inspect the AAR, POM, sources and Javadoc archives. Run the independent minified consumer on the exact candidate. Check for private files, unexpected dependencies, permissions and shrinker rules.
4. Only with separate release authorization, arrange isolated signing credentials. Follow [Central requirements](https://central.sonatype.org/publish/requirements/) for detached signatures and checksums on the release artifacts. Use a separate clean staging directory containing only the authorized version. Exclude local metadata and sample binaries.
5. Validate with the [Central Portal upload process](https://central.sonatype.org/publish/publish-portal-upload/) using manual publication. Verify validation results, obtain final release approval, then publish, resolve in a clean consumer and tag the same sources.

No public publishing repository, token, signing key or release action is configured. The local repository ZIP is unsigned and unsuitable for direct Portal upload.
