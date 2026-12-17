#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
scripts/fetch-moss.sh
cargo build --release --locked -j "$JOBS"
cmake -S native -B build/cpu -G Ninja -DCMAKE_BUILD_TYPE=Release -DMT_GGML_RUNTIME_DIR=
cmake --build build/cpu -j "$JOBS"
mkdir -p "$jni" build/phone/assets
rm -f "$jni"/libggml*.so "$jni/libastra_htp.so" build/phone/assets/v79.bin
cp target/release/libandroid_transcribe_app.so "$PREFIX/lib/libc++_shared.so" build/cpu/libastra_cpu.so "$jni/"
for lib in "$jni"/*.so; do
    patchelf --remove-rpath "$lib"
    llvm-strip --strip-debug "$lib"
done
cat build/moss-src/LICENSE build/moss-src/third_party/ggml/LICENSE >build/phone/assets/MOSS-LICENSES.txt
if [ "${PRIVATE_HTP:-0}" = 1 ]; then
    : "${MOSS_RUNTIME:?Set MOSS_RUNTIME to your private snapshot}"
    python scripts/stage-htp.py "$MOSS_RUNTIME"
    cmake -S native -B build/htp -G Ninja -DCMAKE_BUILD_TYPE=Release -DMT_GGML_RUNTIME_DIR="$MOSS_RUNTIME"
    cmake --build build/htp -j "$JOBS"
    python scripts/stage-htp.py "$MOSS_RUNTIME" "$jni"
    scripts/driver.sh
fi
