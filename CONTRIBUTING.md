# Contributing

Use JDK 17, Node 22 and an Android SDK with platform 36, build tools 35.0.0, platform tools and a current WebView. Run the [verification commands](docs/release.md) before submitting. The JavaScript file in the library is both the production resource and the test fixture.

Keep one web FIFO and one native slot. Include a failing regression test for changes to queue order, permission boundaries, navigation or engine behavior. Describe any new browser-visible differences in [compatibility](docs/compatibility.md). For device reports include Android API, WebView and engine versions, installed language, connectivity, event order and whether anyone actually heard speech. Use public synthetic text only.

Review [the trust boundary](SECURITY.md). Keep private data, signing material, device identifiers, raw logcat and local SDK paths out of contributions. Contributions to the original project use Apache-2.0.
