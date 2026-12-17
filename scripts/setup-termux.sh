#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
mkdir -p build/host
(
    cd build/host
    apt-get download aapt2 android-tools libzopfli fmt patchelf
    for f in *.deb; do dpkg-deb -x "$f" .; done
)
aapt2 version
adb version
patchelf --version
if [ ! -f "$ANDROID_HOME/platforms/android-36/android.jar" ] ||
   [ ! -f "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar" ]; then
    sh "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME"         "platforms;android-36" "build-tools;35.0.0"
fi
