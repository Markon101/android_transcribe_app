"""Check stored ARM64 entries, runtime dependency closure, and app DEX linkage in the final ZIP."""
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
OBJECT_METHODS = {
    ("<init>", "()V"), ("equals", "(Ljava/lang/Object;)Z"), ("hashCode", "()I"),
    ("toString", "()Ljava/lang/String;"), ("getClass", "()Ljava/lang/Class;"),
    ("notify", "()V"), ("notifyAll", "()V"), ("wait", "()V"), ("wait", "(J)V"), ("wait", "(JI)V"),
    ("clone", "()Ljava/lang/Object;"), ("finalize", "()V"),
}


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def _uleb128(data, off):
    val = 0
    shift = 0
    while True:
        b = data[off]
        off += 1
        val |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return val, off
        shift += 7


def _mutf8(data, off):
    _, off = _uleb128(data, off)
    end = data.index(b"\x00", off)
    return data[off:end].decode("utf-8", errors="replace")


def _parse_dex(data):
    header = struct.unpack_from("<8sI20sIIIIIIIIIIIIIIIIIIII", data, 0)
    (
        _, _, _, _, _, _, _, _, _,
        str_sz, str_off, type_sz, type_off, proto_sz, proto_off,
        field_sz, field_off, method_sz, method_off, cls_sz, cls_off, _, _,
    ) = header
    strings = [_mutf8(data, struct.unpack_from("<I", data, str_off + i * 4)[0]) for i in range(str_sz)]
    types = [strings[struct.unpack_from("<I", data, type_off + i * 4)[0]] for i in range(type_sz)]
    protos = []
    for i in range(proto_sz):
        _, ret_idx, params_off = struct.unpack_from("<III", data, proto_off + i * 12)
        params = []
        if params_off:
            sz, = struct.unpack_from("<I", data, params_off)
            for j in range(sz):
                params.append(types[struct.unpack_from("<H", data, params_off + 4 + j * 2)[0]])
        protos.append("(" + "".join(params) + ")" + types[ret_idx])
    fields = [
        (types[c], types[t], strings[n])
        for c, t, n in (struct.unpack_from("<HHI", data, field_off + i * 8) for i in range(field_sz))
    ]
    methods = [
        (types[c], protos[p], strings[n])
        for c, p, n in (struct.unpack_from("<HHI", data, method_off + i * 8) for i in range(method_sz))
    ]
    classes = {}
    for i in range(cls_sz):
        c_idx, _, super_idx, iface_off, _, _, cd_off, _ = struct.unpack_from("<IIIIIIII", data, cls_off + i * 32)
        super_name = types[super_idx] if super_idx != 0xFFFFFFFF else None
        ifaces = []
        if iface_off:
            sz, = struct.unpack_from("<I", data, iface_off)
            for j in range(sz):
                ifaces.append(types[struct.unpack_from("<H", data, iface_off + 4 + j * 2)[0]])
        c_fields = set()
        c_methods = set()
        if cd_off:
            off = cd_off
            sf_sz, off = _uleb128(data, off)
            if_sz, off = _uleb128(data, off)
            dm_sz, off = _uleb128(data, off)
            vm_sz, off = _uleb128(data, off)
            idx = 0
            for _ in range(sf_sz):
                d, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                idx += d
                c_fields.add((fields[idx][2], fields[idx][1]))
            idx = 0
            for _ in range(if_sz):
                d, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                idx += d
                c_fields.add((fields[idx][2], fields[idx][1]))
            idx = 0
            for _ in range(dm_sz):
                d, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                idx += d
                c_methods.add((methods[idx][2], methods[idx][1]))
            idx = 0
            for _ in range(vm_sz):
                d, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                _, off = _uleb128(data, off)
                idx += d
                c_methods.add((methods[idx][2], methods[idx][1]))
        classes[types[c_idx]] = (super_name, ifaces, c_fields, c_methods)
    return classes, fields, methods


def check_dex_linkage(apk):
    """Ensure every app-class field/method reference across all DEX files resolves."""
    all_cls = {}
    frefs = []
    mrefs = []
    dex_names = sorted(n for n in apk.namelist() if n.endswith(".dex"))
    for name in dex_names:
        cls, fs, ms = _parse_dex(apk.read(name))
        all_cls.update(cls)
        frefs.extend((name, f) for f in fs)
        mrefs.extend((name, m) for m in ms)

    def resolves(cls, key, is_method):
        seen = set()
        stack = [cls]
        while stack:
            c = stack.pop()
            if c in seen:
                continue
            seen.add(c)
            if c == "Ljava/lang/Object;":
                if is_method and key in OBJECT_METHODS:
                    return True
                continue
            if c not in all_cls:
                return True
            sup, ifaces, fs, ms = all_cls[c]
            if key in (ms if is_method else fs):
                return True
            if sup:
                stack.append(sup)
            stack.extend(ifaces)
        return False

    bad = []
    for dex, (cls, ftype, fname) in frefs:
        if cls.startswith("Ldev/notune/transcribe/") and (cls not in all_cls or not resolves(cls, (fname, ftype), False)):
            bad.append(f"{dex}: missing field {cls}->{fname}:{ftype}")
    for dex, (cls, proto, mname) in mrefs:
        if cls.startswith("Ldev/notune/transcribe/") and (cls not in all_cls or not resolves(cls, (mname, proto), True)):
            bad.append(f"{dex}: missing method {cls}->{mname}{proto}")
    require(not bad, "Unresolved app DEX references:\n" + "\n".join(bad[:20]))
    app_count = sum(1 for c in all_cls if c.startswith("Ldev/notune/transcribe/"))
    print(f"DEX linkage ok ({len(dex_names)} dex files, {app_count} app classes)")


with zipfile.ZipFile(sys.argv[1]) as apk, tempfile.TemporaryDirectory() as tmp:
    files = apk.namelist()
    require("classes.dex" in files and "AndroidManifest.xml" in files, "Incomplete APK")
    check_dex_linkage(apk)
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
