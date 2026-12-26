"""Validate a private S25 snapshot, or stage copies for a local debug APK."""
import hashlib
import json
import os
import zipfile
from pathlib import Path
import shutil
import subprocess
import sys

runtime = Path(sys.argv[1]).resolve()
data = (runtime / "manifest.json").read_bytes()
if hashlib.sha256(data).hexdigest() != "bd65b3223cfdd93ca509fd3ed2185a6446faab42d116135a2bab4641f26e2a2c":
    sys.exit("Unexpected private S25 runtime manifest")
manifest = json.loads(data)
apk = Path(os.environ.get("ASTRA_R4", "/sdcard/Download/AstraVoice-S25-r4.apk"))
with apk.open("rb") as f:
    if hashlib.file_digest(f, "sha256").hexdigest() != "b1441f4c6527f14b24eb8fe0e47ec49ca850bc231428fccc947d487ae2804574":
        sys.exit("Unexpected r4 runtime archive")
if manifest["ggml_source_head"] != "717597a2aa208a78b773a146544f4d28825ff08b":
    sys.exit("Unexpected runtime revision")
for name, expected in manifest["files"].items():
    with (runtime / name).open("rb") as src:
        if hashlib.file_digest(src, "sha256").hexdigest() != expected:
            sys.exit("Snapshot mismatch " + name)
if len(sys.argv) == 2:
    sys.exit(0)

dest = Path(sys.argv[2])
libs = ["libggml" + suffix + ".so" for suffix in ("", "-base", "-cpu", "-hexagon", "-opencl")]
# The r4 Android driver uses public dlopen. The raw Termux snapshot's
# sphal lookup fails in ART even though both have the same ggml revision.
assets = Path("app/src/main/assets")
assets.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(apk) as z:
    dsp = z.read("assets/v79.bin")
    if dsp != (runtime / "lib/libggml-htp-v79.so").read_bytes():
        sys.exit("DSP mismatch")
    (assets / "v79.bin").write_bytes(dsp)
    for name in libs + ["libc++_shared.so"]:
        (dest/name).write_bytes(z.read("lib/arm64-v8a/" + name))
target = dest / "libastra_htp.so"
shutil.copyfile("build/htp/libastra_htp.so", target)
args = ["patchelf", "--page-size", "16384", "--remove-rpath"]
for lib in libs:
    args += ["--replace-needed", lib + ".0", lib]
subprocess.run([*args, target], check=True)
