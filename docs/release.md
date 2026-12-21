# Build and stage 0.1.0

**Local candidate only.** No publishing endpoint or credentials are configured. The [version catalog](../gradle/libs.versions.toml) pins the release version and dependencies. The wrapper pins Gradle 8.13 and [its checksum](https://gradle.org/release-checksums/). Use JDK 17, SDK platform 36, build tools 35.0.0, platform tools, Node 22 and Python 3.9+. Set JAVA_HOME and ANDROID_HOME. The sample and library support API 23 and above, subject to WebView capabilities.

## Local verification

Start with a clean checkout. Leave the WVS variables unset for the local example. Select a dedicated test device with ANDROID_SERIAL if multiple devices are attached. Check the target before running tests. A missing supported WebView fails the suite. The renderer termination test requires API 29+. The [CI workflow](../.github/workflows/verify.yml) uses a read-only repository token, runs WebView and worker tests on API 35 and needs no signing credentials.

```sh
node --test tests/*.mjs
./gradlew :library:testDebugUnitTest :library:testReleaseUnitTest :library:lint :sample:lint :library:lintRelease :sample:lintRelease
./gradlew :library:assembleRelease :sample:assembleDebug bundleLocalRepository
./gradlew -p consumer clean assembleRelease
./gradlew -p consumer :dependencies --configuration releaseRuntimeClasspath
python3 tests/artifacts.py
./gradlew :library:connectedDebugAndroidTest
git diff --check
```

Use `--offline` with Gradle only when all dependencies are cached. Save the XML under `library/build/outputs/androidTest-results/connected/debug/` before another run replaces it. For an approved device with installed offline English and Hindi data, check the output route and set a safe volume. Run the following opt-in real speech tests, then the [hardware checklist](verification.md#60-second-hardware-check).

```sh
./gradlew :library:connectedDebugAndroidTest -PrealSpeech -Pandroid.testInstrumentationRunnerArguments.class=dev.webview.speech.RealSpeechTest
./gradlew :sample:installDebug
adb shell am start -n dev.webview.sample/.MainActivity
```

## Local Maven consumption

`./gradlew :library:publishReleasePublicationToLocalTestRepository` writes to `build/repo`. The root `bundleLocalRepository` task generates `build/distributions/webview-speech-synthesis-local-maven.zip`. It selects only the current AAR, POM, module, sources, Javadoc and their four checksum types from the exact group and version. Older publications and Maven repository metadata stay outside the ZIP. No dynamic versions or snapshots. The [standalone Java consumer](../consumer/settings.gradle.kts) resolves this module exclusively from the local repository. See [integration](../README.md#add-the-library).

Both builds and the verification script read `WVS_GROUP` with default `local.example`. Use the same environment for **every** step. For a rehearsal in another checkout, `export WVS_GROUP=org.example.dryrun` targets another example group. Leave it unset for the normal sample. The verifier checks the exact archive inventory, checksums, coordinates, POM dependencies, module file hashes, matching sources, Handle docs, identical AAR, JS in both APKs, unchanged HTML and merged permissions.

## Maintainer release checklist

1. Obtain approval to push the candidate branch. Verify the [workflow](https://github.com/libinvbabu/webview-speech-synthesis/actions/workflows/verify.yml) passed on the exact reviewed SHA. Recheck the SHA after any change. Complete the API 23 and physical Google and additional OEM engine runs. Record audible Hindi separately from callbacks. Recheck privacy, licenses, API compatibility and [draft notes](../CHANGELOG.md).
2. Check the logged-in [Central namespace list](https://central.sonatype.org/register/namespace/) and publishing authority. The repository name by itself proves no Central access. Only use `io.github.libinvbabu` after confirming that exact namespace and the approved public POM identity. Set `WVS_GROUP`, `WVS_DEVELOPER_ID`, `WVS_DEVELOPER_NAME` and `WVS_DEVELOPER_URL` to approved public metadata. Keep private contact details out of artifacts. Rebuild and repeat all local checks and the independent consumer with those values. Confirm SCM, license and dependency versions in the generated POM.
3. With separate signing approval, arrange an isolated GnuPG keyring and agent outside this project. Follow [Central's signing guidance](https://central.sonatype.org/publish/requirements/gpg/) for public key availability. Only the **public fingerprint** goes in `WVS_SIGNING_FINGERPRINT`. Never put key material or passphrases in commands, files here, CI or logs. The opt-in command uses the local agent. It refuses the default example group, missing public metadata, stale metadata or a short key ID. It cannot verify namespace ownership.

```sh
python3 tests/artifacts.py --sign "$WVS_SIGNING_FINGERPRINT"
```

4. Inspect `build/distributions/webview-speech-synthesis-0.1.0-${WVS_GROUP}-signed.zip` from a successful run. It contains exactly five primary files, 20 checksums (MD5, SHA-1, SHA-256 and SHA-512) and five locally verified detached ASCII signatures. No signatures for checksums, checksums for signatures, local metadata, sample APK or other versions. Archive its SHA-256 with the reviewed commit. The [Central requirements](https://central.sonatype.org/publish/requirements/) govern the final metadata, checksums and signatures. Neither the unsigned local ZIP nor a fixture-signed rehearsal is a public candidate.
5. Only after separate authorization for staging, use [Portal manual upload](https://central.sonatype.org/publish/publish-portal-upload/) and review the validation outcome before any release approval. This repository performs no upload. Leave the deployment unpublished until explicit approval. After a future approved publication, verify resolution in a clean external app before advertising the public coordinates or tagging the reviewed revision.

## Rollback

Before distribution, discard the staged candidate and rebuild from the corrected revision. In an app, revoke foreground approval, close the handle, remove installation and load the original page in a fresh WebView. Keep a host feature switch until the target provider matrix has passed. An already distributed version needs a new corrective version.
