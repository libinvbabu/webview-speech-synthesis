"""Verify the exact, local-only release and optionally stage detached signatures offline."""
import argparse
import hashlib
from io import BytesIO
import json
import os
import re
import subprocess
import tempfile
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile, ZIP_DEFLATED

if not __debug__:
    raise SystemExit("Artifact checks require normal Python mode")

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--sign", metavar="PUBLIC_FINGERPRINT", help="Stage a signed ZIP using local GnuPG")
args = parser.parse_args()
group = os.environ.get("WVS_GROUP", "local.example")
assert re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+", group)
artifact = "webview-speech-synthesis"
version = "0.1.0"
base = f"{artifact}-{version}"
directory = Path(group.replace(".", "/")) / artifact / version
repo = Path("build/repo") / directory
dist = Path("build/distributions")
bundle = dist / f"{artifact}-local-maven.zip"
primary = [base + ext for ext in (".aar", ".module", ".pom", "-sources.jar", "-javadoc.jar")]
hashes = ("md5", "sha1", "sha256", "sha512")
extensions = [""] + ["." + h for h in hashes]
expected = {(directory / (file + ext)).as_posix() for file in primary for ext in extensions}
snapshot = BytesIO(bundle.read_bytes())
with ZipFile(snapshot) as package:
    files = [entry.filename for entry in package.infolist() if not entry.is_dir()]
    assert sorted(files) == sorted(expected), "Missing, duplicate or stale files in ZIP"
    for name in primary:
        data = (repo / name).read_bytes()
        assert package.read((directory / name).as_posix()) == data
        for algorithm in hashes:
            key = (directory / (name + "." + algorithm)).as_posix()
            assert package.read(key).decode().strip() == hashlib.new(algorithm, data).hexdigest(), key

pom = ElementTree.parse(repo / (base + ".pom"))


def field(path):
    return pom.findtext("/".join("{*}" + name for name in path.split("/")))


assert [field(k) for k in ("groupId", "artifactId", "version", "packaging")] == [group, artifact, version, "aar"]
for key in ("name", "description", "url", "licenses/license/name", "licenses/license/url",
            "developers/developer/name", "developers/developer/url", "scm/url", "scm/connection",
            "scm/developerConnection"):
    assert field(key), key
deps = {tuple(d.findtext("{*}" + k) for k in ("groupId", "artifactId", "version"))
        for d in pom.findall(".//{*}dependency")}
assert deps == {("org.jetbrains.kotlin", "kotlin-stdlib", "2.2.21"), ("androidx.webkit", "webkit", "1.14.0")}, deps
module = json.loads((repo / (base + ".module")).read_text())
assert [module["component"][k] for k in ("group", "module", "version")] == [group, artifact, version]
for variant in module["variants"]:
    for item in variant.get("files", []):
        assert item["url"] in primary, item
        assert item["sha256"] == hashlib.sha256((repo / item["url"]).read_bytes()).hexdigest()

with ZipFile(repo / (base + "-sources.jar")) as sources:
    root = Path("library/src/main/java")
    for source in root.rglob("*.kt"):
        assert sources.read(source.relative_to(root).as_posix()) == source.read_bytes()
with ZipFile(repo / (base + "-javadoc.jar")) as docs:
    handle = docs.read("dev/webview/speech/WebViewSpeechSynthesis.Handle.html")
    assert all(method in handle for method in (b"stop", b"onPageStarted", b"setForeground", b"close"))
print(group, artifact, version, "POM, module, sources, API docs, ZIP and 20 checksums verified")

js = Path("library/src/main/res/raw/wvs_synthesis.js").read_bytes()
aar = Path("library/build/outputs/aar/library-release.aar")
assert aar.read_bytes() == (repo / (base + ".aar")).read_bytes()
with ZipFile(aar) as archive:
    assert archive.read("res/raw/wvs_synthesis.js") == js
    assert not any(name.endswith(".so") for name in archive.namelist())
    assert b"uses-permission" not in archive.read("AndroidManifest.xml")
outputs = [aar, bundle]
for project, variant in [("consumer", "release"), ("sample", "debug")]:
    manifest, = Path(f"{project}/build/intermediates/merged_manifest/{variant}").glob("*/AndroidManifest.xml")
    root = ElementTree.parse(manifest)
    assert not any(element.tag.startswith("uses-permission") for element in root.getroot())
    actions = root.findall("queries/intent/action")
    assert len(actions) == 1 and actions[0].get("{http://schemas.android.com/apk/res/android}name") == "android.intent.action.TTS_SERVICE"
    apk, = Path(f"{project}/build/outputs/apk/{variant}").glob("*.apk")
    with ZipFile(apk) as archive:
        assert any(archive.read(f) == js for f in archive.namelist() if f.endswith(".js"))
        if project == "sample":
            assert archive.read("assets/index.html") == Path("sample/src/main/assets/index.html").read_bytes()
    print(project, "TTS query only, zero permissions, bundled JS verified")
    outputs.append(apk)

if args.sign:
    if group == "local.example" or not re.fullmatch("[0-9A-Fa-f]{40}|[0-9A-Fa-f]{64}", args.sign):
        raise SystemExit("Set the approved WVS_GROUP and supply a full public signing fingerprint")
    for key in ("id", "name", "url"):
        value = os.environ.get("WVS_DEVELOPER_" + key.upper())
        if not value or field("developers/developer/" + key) != value:
            raise SystemExit("Rebuild with the approved public developer ID, name and URL")
    # Sign the exact verified bytes, outside the Gradle repo. No agent credentials in project files.
    target = dist / f"{base}-{group}-signed.zip"
    gpg = ["gpg", "--no-options", "--batch", "--no-tty", "--no-auto-key-retrieve"]
    with tempfile.TemporaryDirectory(dir=dist) as work:
        temp = Path(work)
        staged = temp / "staged.zip"
        with ZipFile(snapshot) as package, ZipFile(staged, "w", ZIP_DEFLATED) as output:
            for name in sorted(expected):
                output.writestr(name, package.read(name))
            for file in primary:
                path = temp / file
                path.write_bytes(package.read((directory / file).as_posix()))
                sig = path.with_suffix(path.suffix + ".asc")
                subprocess.run(gpg + ["--local-user", args.sign, "--armor", "--detach-sign", str(path)], check=True)
                result = subprocess.check_output(gpg + ["--status-fd", "1", "--verify", str(sig), str(path)],
                                                 stderr=subprocess.DEVNULL, text=True)
                assert any(args.sign.upper() in line.split()[2:] for line in result.splitlines()
                           if line.startswith("[GNUPG:] VALIDSIG "))
                output.write(sig, (directory / sig.name).as_posix())
        with ZipFile(staged) as check:
            assert check.testzip() is None
            assert set(check.namelist()) == expected | {(directory / (name + ".asc")).as_posix() for name in primary}
        staged.replace(target)
    outputs.append(target)
    print("Five detached signatures verified locally. No upload performed.")

for path in outputs + [repo / file for file in primary]:
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path, path.stat().st_size, "bytes")
