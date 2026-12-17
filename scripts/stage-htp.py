"""Validate a private S25 snapshot, or stage copies for a local debug APK."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys

runtime = Path(sys.argv[1]).resolve()
manifest = json.loads((runtime / "manifest.json").read_bytes())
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
for name in libs + ["libastra_htp.so"]:
    target = dest / name
    src = runtime / "lib" / name if name in libs else Path("build/htp") / name
    shutil.copyfile(src, target)
    # Only shorten existing strings. Preserve the original load segments.
    args = ["patchelf", "--page-size", "16384", "--remove-rpath"]
    if name in libs:
        args += ["--set-soname", name]
    for lib in libs:
        args += ["--replace-needed", lib + ".0", lib]
    subprocess.run([*args, target], check=True)
assets = Path("build/phone/assets")
assets.mkdir(parents=True, exist_ok=True)
# This is an ELF32 CDSP payload, never an Android arm64 JNI library.
shutil.copyfile(runtime / "lib/libggml-htp-v79.so", assets / "v79.bin")
