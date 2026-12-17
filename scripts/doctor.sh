#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
uname -m
getprop ro.build.version.sdk
python -c 'import os; print("Page bytes",os.sysconf("SC_PAGE_SIZE"))'
df -h .
grep -E 'MemAvailable|SwapFree' /proc/meminfo
cat /proc/self/cgroup
for tool in git cargo rustc clang cmake ninja java patchelf adb llvm-strip readelf; do
    command -v "$tool"
    "$tool" --version 2>&1 | head -1
done
aapt2 version
test -f "$ANDROID_HOME/platforms/android-36/android.jar"
test -f "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar"
