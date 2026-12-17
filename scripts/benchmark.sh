#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
: "${MOSS_MODEL:?Set MOSS_MODEL to a compatible local GGUF}"
scripts/fetch-moss.sh
d=build/art
mkdir -p "$d"
javac --release 8 -Xlint:-options -classpath "$ANDROID_HOME/platforms/android-36/android.jar" \
    -d "$d" tests/TranscribeFileActivity.java
java -cp "$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 \
    --min-api 26 --output "$d" "$d/dev/notune/transcribe/TranscribeFileActivity.class" "$d/dev/notune/transcribe/MainActivity.class"
exec python scripts/benchmark.py "${APK:-$apk}" "$MOSS_MODEL" "$@"
