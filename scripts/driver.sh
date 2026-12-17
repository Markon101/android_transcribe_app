#!/bin/sh
# Use ggml's standard dlopen path for Android public vendor libraries.
# Relink the matched host backend only. Never rebuild in the Qwen tree.
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
: "${QWEN_ROOT:?Set QWEN_ROOT to the matching NPU-Max checkout}"
src="$QWEN_ROOT/ggml"
sdk="$QWEN_ROOT/.cache/npu/toolchain/sdk/6.6.0.0"
build="$QWEN_ROOT/.cache/npu-max/build/src/ggml-hexagon"
[ "$(git -C "$src" rev-parse HEAD)" = 717597a2aa208a78b773a146544f4d28825ff08b ]
test -z "$(git -C "$src" status --porcelain)"
cmp "$build/libggml-hexagon.so" "$MOSS_RUNTIME/lib/libggml-hexagon.so"
clang++ -std=gnu++17 -O3 -DNDEBUG -fPIC -DGGML_BACKEND_BUILD -DGGML_BACKEND_SHARED \
    -DGGML_SCHED_MAX_COPIES=4 -DGGML_SHARED -Dggml_hexagon_EXPORTS \
    -I"$sdk/ipc/fastrpc/rtld/ship/android_aarch64" -I"$src/src" -I"$src/src/ggml-hexagon/htp" \
    -I"$build" -I"$src/include" -I"$sdk/incs" -I"$sdk/incs/stddef" -I"$sdk/utils/examples" \
    "$src/src/ggml-hexagon/htp-drv.cpp" -shared -llog -ldl \
    "$build/CMakeFiles/htp_iface.dir/htp_iface_stub.c.o" \
    "$build/CMakeFiles/ggml-hexagon.dir/ggml-hexagon.cpp.o" \
    "$jni/libggml-base.so" -Wl,-soname,libggml-hexagon.so,-z,max-page-size=16384,--no-undefined \
    -o "$jni/libggml-hexagon.so"
patchelf --remove-rpath "$jni/libggml-hexagon.so"
