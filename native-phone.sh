set -eu
out=$PWD/app/src/main/jniLibs/arm64-v8a
mkdir -p "$out" app/src/main/assets
cmake -G Ninja -S app/src/main/cpp -B build/engine -DANDROID_ABI=arm64-v8a -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 -DGGML_OPENMP=OFF -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL" -DCMAKE_POSITION_INDEPENDENT_CODE=ON
cmake --build build/engine --target offlinevoice -j3
cp build/engine/libofflinevoice.so "$out"
llvm-strip --strip-unneeded "$out/libofflinevoice.so"
"$HOME/projects/android_transcribe_app/build/host$PREFIX/bin/patchelf" --remove-rpath "$out/libofflinevoice.so"
