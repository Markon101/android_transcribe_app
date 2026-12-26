#!/bin/sh
# Build the two isolated plugins from pinned sources, retaining the matched
# private runtime for the Termux ARM64 handset build only.
set -eu
cd "$(dirname "$0")"
rev=a23dc86cc938f50f199e44c4d49d03e1d0b129c3
repo=${MOSS_REPO:-../fork}
runtime=${MOSS_RUNTIME:-"$repo/.cache/npu-runtime"}
runtime=$(realpath "$runtime")
host="$HOME/projects/android_transcribe_app/build/host$PREFIX"
export PATH="$host/bin:$PATH" LD_LIBRARY_PATH="$host/lib:${LD_LIBRARY_PATH:-$PREFIX/lib}"
python native/stage-htp.py "$runtime"
src=build/moss-src
mkdir -p "$src"
if [ ! -f "$src/.astra-revision" ]; then
    test -z "$(ls -A "$src")" || { echo "Use a clean build/moss-src" >&2; exit 1; }
    ggml=$(git -C "$repo" rev-parse "$rev:third_party/ggml")
    git -C "$repo" archive -o "$PWD/build/moss-src.tar" "$rev"
    tar -xf build/moss-src.tar -C "$src"
    git -C "$repo/third_party/ggml" archive -o "$PWD/build/moss-src.tar" "$ggml"
    tar -xf build/moss-src.tar -C "$src/third_party/ggml"
    rm build/moss-src.tar
    echo "$rev" >"$src/.astra-revision"
fi
test "$(cat "$src/.astra-revision")" = "$rev" || { echo "Stale build/moss-src" >&2; exit 1; }
for mode in htp cpu; do
    lib=
    if [ "$mode" = htp ]; then lib=$runtime; fi
    cmake -S native -B "build/$mode" -G Ninja -DCMAKE_BUILD_TYPE=Release -DMT_GGML_RUNTIME_DIR="$lib"
    cmake --build "build/$mode" --target "astra_$mode" -j"${JOBS:-2}"
done
jni=app/src/main/jniLibs/arm64-v8a
mkdir -p "$jni"
cp build/cpu/libastra_cpu.so "$jni/"
patchelf --remove-rpath "$jni/libastra_cpu.so"
llvm-strip --strip-debug "$jni/libastra_cpu.so"
python native/stage-htp.py "$runtime" "$jni"
