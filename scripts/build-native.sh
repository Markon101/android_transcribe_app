#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
cargo build --release --locked -j "$JOBS"
mkdir -p "$jni"
cp target/release/libandroid_transcribe_app.so "$PREFIX/lib/libc++_shared.so" "$jni/"
for lib in "$jni"/*.so; do
    patchelf --remove-rpath "$lib"
    llvm-strip --strip-debug "$lib"
done
