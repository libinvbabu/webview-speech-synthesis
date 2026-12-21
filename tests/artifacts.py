"""Run after the local Maven publication and the independent R8 consumer."""
from hashlib import sha256
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

js = Path("library/src/main/res/raw/wvs_synthesis.js").read_bytes()
aar = Path("library/build/outputs/aar/library-release.aar")
repo = Path("build/repo/local/example/webview-speech-synthesis/0.1.0-local")
published, = repo.glob("*.aar")
assert aar.read_bytes() == published.read_bytes()
pom, = repo.glob("*.pom")
deps = {el.text for el in ElementTree.parse(pom).findall(".//{*}dependency/{*}artifactId")}
assert deps == {"kotlin-stdlib", "webkit"}, deps
for kind in ("sources", "javadoc"):
    jar, = repo.glob(f"*-{kind}.jar")
    with ZipFile(jar) as archive:
        assert any("WebViewSpeechSynthesis" in f for f in archive.namelist()), jar
with ZipFile(aar) as archive:
    assert archive.read("res/raw/wvs_synthesis.js") == js
    assert not any(name.endswith(".so") for name in archive.namelist())
    assert b"uses-permission" not in archive.read("AndroidManifest.xml")
for module, variant in [("consumer", "release"), ("sample", "debug")]:
    manifest, = Path(f"{module}/build/intermediates/merged_manifest/{variant}").glob("*/AndroidManifest.xml")
    root = ElementTree.parse(manifest)
    assert not root.findall("uses-permission")
    actions = root.findall("queries/intent/action")
    assert len(actions) == 1 and actions[0].get("{http://schemas.android.com/apk/res/android}name") == "android.intent.action.TTS_SERVICE"
    apk, = Path(f"{module}/build/outputs/apk/{variant}").glob("*.apk")
    with ZipFile(apk) as archive:
        assert any(archive.read(f) == js for f in archive.namelist() if f.endswith(".js"))
        if module == "sample":
            assert archive.read("assets/index.html") == Path("sample/src/main/assets/index.html").read_bytes()
    print(module, "TTS query only, zero permissions, bundled JS verified")
for path in (aar, apk):
    print(sha256(path.read_bytes()).hexdigest(), path, path.stat().st_size, "bytes")
