"""Build and stage two signed APKs, checksums and their update feed. Does not commit or push."""
from pathlib import Path
import hashlib, json, os, re, shutil, subprocess, sys
from xml.etree import ElementTree

root = Path(__file__).resolve().parents[1]
out = root / "apk"
sdk = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or
           Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
tools = sdk / "build-tools/36.0.0"
cert = "0f351c8e8362be95b4da3a1628723e2475d1f0014826ca6a4cf4beebd5c3c196"
ns = "{http://schemas.android.com/apk/res/android}"
if len(sys.argv) != 2 or not re.fullmatch(r"v[0-9]+(?:\.[0-9]+){1,3}", sys.argv[1]):
    sys.exit("Usage: python tools/prepare.py v1.8.0")
tag = sys.argv[1]
feed = {"tag": tag}
notes = json.loads((root/"tools/notes.json").read_text(encoding="utf8"))
staged = {}
for module, base in [("album", "Shiguang"), ("admin", "Shiguang-Admin")]:
    path = root/module
    m = ElementTree.parse(path/"AndroidManifest.xml").getroot()
    version = m.attrib[ns+"versionName"]
    code = int(m.attrib[ns+"versionCode"])
    package = m.attrib["package"]
    subprocess.run([sys.executable, path/"build.py"], check=True)
    apk = root/"bin"/f"{base}-{version}.apk"
    result = subprocess.check_output(["java","-jar",tools/"lib/apksigner.jar","verify","--print-certs",apk], text=True)
    if "Signer #1 certificate SHA-256 digest: "+cert not in result:
        sys.exit("Unexpected signer. Set SHIGUANG_SIGNING_DIR to the original signing directory.")
    info = subprocess.check_output([tools/"aapt2.exe","dump","badging",apk]).decode("utf8")
    if not info.startswith(f"package: name='{package}' versionCode='{code}' versionName='{version}'"):
        sys.exit("APK does not match the manifest")
    if not 0 < len(notes[module]) <= 360:
        sys.exit("Check tools/notes.json")
    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    feed[package] = dict(version=version,code=code,sha256=sha,size=apk.stat().st_size,notes=notes[module])
    staged[base+".apk"] = (apk,sha)
out.mkdir(exist_ok=True)
for name,(apk,_) in staged.items():
    shutil.copyfile(apk,out/name)
(out/"SHA256SUMS.txt").write_bytes("".join(f"{staged[n][1]}  {n}\n" for n in sorted(staged)).encode())
(out/"updates.json").write_text(json.dumps(feed,indent=2,ensure_ascii=False)+"\n", encoding="utf8",newline="\n")
print("Prepared",tag,"in",out)
