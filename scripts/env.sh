# Source from repository root.
if [ -f config/local.env ]; then . ./config/local.env; fi
: "${PREFIX:?Run in Termux}"
: "${ANDROID_HOME:=$HOME/android-sdk}"
: "${JOBS:=3}"
host="$PWD/build/host$PREFIX"
export ANDROID_HOME
export PATH="$host/bin:$PATH"
export LD_LIBRARY_PATH="$host/lib:${LD_LIBRARY_PATH:-$PREFIX/lib}"
export TRANSCRIBE_CMAKE_ARGS="-DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 -DGGML_OPENMP=OFF"
jni="$PWD/build/phone/jni/arm64-v8a"
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
