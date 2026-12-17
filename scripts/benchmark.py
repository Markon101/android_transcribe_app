"""ART/JNI control using unextracted APK libraries under the Termux UID."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import wave
import zipfile


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def pcm(path):
    with wave.open(str(path)) as wav:
        if wav.getparams()[:3] != (1, 2, 16000):
            raise ValueError("Expected mono PCM16 at 16 kHz")
        return wav.readframes(wav.getnframes())


def sample(pid):
    proc = Path("/proc") / str(pid)
    status = (proc / "status").read_text()
    masks = set()
    for thread in (proc / "task").iterdir():
        try:
            masks.add(tuple(sorted(os.sched_getaffinity(int(thread.name)))))
        except ProcessLookupError:
            continue
    temps = {}
    for zone in (1, 16, 60):
        sensor = Path(f"/sys/class/thermal/thermal_zone{zone}")
        try:
            temps[(sensor / "type").read_text().strip()] = int((sensor / "temp").read_text())
        except (OSError, ValueError):
            pass
    return dict(group=next(s for s in (proc / "cgroup").read_text().splitlines()
                           if ":cpuset:" in s), masks=sorted(masks), thermal_raw=temps,
                rss_kib=int(re.search(r"VmRSS:\s+(\d+)", status)[1]))


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path)
parser.add_argument("model", type=Path)
parser.add_argument("backend", choices=("cpu", "htp"))
parser.add_argument("--second", type=Path, help="append another WAV after 500 ms")
parser.add_argument("--upstream", type=Path, help="switch to a transcribe.cpp model and back")
parser.add_argument("--ui", action="store_true", help="also check the benchmark JNI callback")
parser.add_argument("--long", action="store_true")
args = parser.parse_args()
if not args.model.is_file():
    parser.error("missing model")
Path("runs").mkdir(exist_ok=True)
d = Path(tempfile.mkdtemp(prefix=args.backend + "-", dir="runs")).resolve()
print(d, flush=True)
(d / "models").mkdir()
(d / "models/sample.gguf").symlink_to(args.model.resolve())
if args.upstream:
    (d / "models/other.gguf").symlink_to(args.upstream.resolve(strict=True))
(d / "active_model").write_text("sample.gguf")
(d / "model_threads").write_text("4")
shutil.copyfile("build/art/classes.dex", d / "classes.dex")
(d / "classes.dex").chmod(0o400)
audio = pcm("build/moss-src/tests/fixtures/" + ("long.wav" if args.long else "short.wav"))
if args.second:
    audio += bytes(16000) + pcm(args.second)
(d / "test.raw").write_bytes(audio)
env = {k: v for k, v in os.environ.items()
       if not k.startswith(("MTD_", "GGML_", "ADSP_", "ASTRA_", "LD_"))}
libs = str(args.apk.resolve()) + "!/lib/arm64-v8a"
env.update(TEST_FILES=str(d), CLASSPATH=str(d / "classes.dex"), LD_LIBRARY_PATH=libs,
           MTD_TIMING="1")
env.pop("TEST_UI", None)
if args.ui:
    env["TEST_UI"] = "1"
if args.backend == "htp":
    with zipfile.ZipFile(args.apk) as apk:
        (d / "libggml-htp-v79.so").write_bytes(apk.read("assets/v79.bin"))
    env.update(ADSP_LIBRARY_PATH=str(d), ASTRA_DSP_READY="1")
else:
    (d / "moss_cpu_only").write_text("1")
identity = dict(apk=sha(args.apk), model=sha(args.model), pcm=sha(d / "test.raw"),
                audio_s=len(audio)/32000, backend=args.backend)
if args.upstream:
    identity["upstream"] = sha(args.upstream)
(d / "inputs.json").write_text(json.dumps(identity))
cmd = ["/system/bin/app_process64", "-Djava.library.path=" + libs, "/system/bin",
       "dev.notune.transcribe.TranscribeFileActivity", str(d / "test.raw")]
rows = []
start = time.monotonic()
with (d / "art.log").open("w") as log, (d / "samples.jsonl").open("w") as series:
    with subprocess.Popen(cmd, env=env, stdout=log, stderr=subprocess.STDOUT) as worker:
        while worker.poll() is None:
            if time.monotonic() - start > 240:
                worker.kill()
                raise SystemExit("ART timeout")
            try:
                row = sample(worker.pid)
            except (OSError, StopIteration, TypeError):
                time.sleep(.1)
                continue
            row["time_s"] = time.monotonic() - start
            rows.append(row)
            print(json.dumps(row), file=series, flush=True)
            time.sleep(.1)
log = (d / "art.log").read_text(errors="replace")
ops = list(map(int, re.findall(r"htp_ops=(\d+)", log)))
ms = list(map(float, re.findall(r"infer_ms=([\d.]+)", log)))
if (worker.returncode or "PASS" not in log or len(ms) != (4 if args.upstream else 2)
        or len(ops) != (3 if args.upstream else 2) + int(args.ui)
        or any((n > 0) != (args.backend == "htp") for n in ops)):
    raise SystemExit("Failed JNI or placement control. Inspect art.log")
segments = re.findall(r"^\[\d+\.\d+–.*$", log, re.M)
if not segments or (args.second and not any(" S02:" in s for s in segments)):
    raise SystemExit("Missing expected speaker output")
summary = dict(**identity, load_ms=list(map(float, re.findall(r"load_ms=([\d.]+)", log))),
               infer_ms=ms, rtf=[t / 1000 / identity["audio_s"] for t in ms],
               speed=[1000 * identity["audio_s"] / t for t in ms], htp_ops=ops,
               peak_sampled_kib=max((r["rss_kib"] for r in rows), default=None),
               groups=sorted({r["group"] for r in rows}), samples=len(rows),
               output=hashlib.sha256("\n".join(segments).encode()).hexdigest())
(d / "summary.json").write_text(json.dumps(summary, indent=2))
print(summary)
