"""Check stored ARM64 entries and runtime dependency closure in the final ZIP."""
import os
import re
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

system = {"libc.so", "libdl.so", "liblog.so", "libm.so", "libOpenSLES.so"}
required = {"libandroidx.graphics.path.so", "libastra_cpu.so", "libofflinevoice.so", "libc++_shared.so"}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


with zipfile.ZipFile(sys.argv[1]) as apk, tempfile.TemporaryDirectory() as tmp:
    files = apk.namelist()
    require("classes.dex" in files and "AndroidManifest.xml" in files, "Incomplete APK")
    require(not any(f.lower().endswith(".gguf") and f != "assets/vad.gguf" for f in files), "Unexpected checkpoint")
    libs = [f for f in files if f.startswith("lib/") and f.endswith(".so")]
    names = {Path(f).name for f in libs}
    require(required <= names and len(names) == len(libs), "Missing or duplicate native libs")
    htp = "libastra_htp.so" in names
    require(htp == ("assets/v79.bin" in files), "DSP payload mismatch")
    require("assets/MOSS-LICENSES.txt" in files, "Missing notices")
    expected = os.environ.get("EXPECT_HTP")
    if expected is not None:
        require(expected == str(int(htp)), "Unexpected hardware profile")
    if htp:
        system.add("libOpenCL.so")
        required.update({"libastra_htp.so", "libggml.so", "libggml-cpu.so",
                         "libggml-opencl.so", "libggml-hexagon.so", "libggml-base.so"})
    require(names == required, f"Unexpected plugin set {names ^ required}")
    for f in libs:
        info = apk.getinfo(f)
        require(f.startswith("lib/arm64-v8a/") and info.compress_type == 0, f)
        apk.fp.seek(info.header_offset + 26)
        offset = info.header_offset + 30 + sum(struct.unpack("<HH", apk.fp.read(4)))
        require(offset % 16384 == 0, f"Bad ZIP alignment {f} at {offset}")
        path = Path(tmp) / Path(f).name
        path.write_bytes(apk.read(f))
        elf = subprocess.check_output(["readelf", "-hldW", path], text=True)
        require("AArch64" in elf and "ELF64" in elf, f"Wrong ABI {f}")
        loads = [int(s.split()[-1], 16) for s in elf.splitlines() if s.strip().startswith("LOAD ")]
        require(loads and min(loads) >= 16384, f"Bad ELF alignment {f}")
        require("RPATH" not in elf and "RUNPATH" not in elf, f"Embedded search path {f}")
        needed = set(re.findall(r"\(NEEDED\).*?\[(.*?)\]", elf))
        require(needed <= names | system, f"Unresolved {f}: {needed - names - system}")
        symbols = subprocess.check_output(["llvm-nm", "-D", "--defined-only", path], text=True)
        if not path.name.startswith("libggml"):
            require(not re.search(r"\bgg(ml|uf)_", symbols), f"Leaked ggml symbols {f}")
        if f.endswith("/libofflinevoice.so"):
            require("Java_dev_notune_transcribe_engine_Native_run" in symbols,
                    "Missing file JNI entry")
        print(f, info.file_size, "bytes, 16 KiB aligned")
