#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
sdk="$HOME/android-sdk"
jar="$sdk/platforms/android-36/android.jar"
d=$(mktemp -d build/review.XXXXXX)
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
javac --release 11 -cp "$jar" -d "$d" tools/ReviewReplay.java
java -Xmx384m -cp "$sdk/build-tools/36.0.0/lib/d8.jar" com.android.tools.r8.D8 --lib "$jar" --min-api 30 --output "$d" "$d/ReviewReplay.class"
cp "$apk" "$d/test.apk"
trap 'rm -f "$d/test.apk"' EXIT
chmod 400 "$d/test.apk" "$d/classes.dex"
CLASSPATH="$PWD/$d/classes.dex:$PWD/$d/test.apk" /system/bin/app_process64 /system/bin ReviewReplay "${MOSS_REPO:-../fork}/.cache/asr"
