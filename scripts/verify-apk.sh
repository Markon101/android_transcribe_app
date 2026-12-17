#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
apk=${1:-$apk}
java -jar "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar" verify --verbose "$apk"
badging=$(aapt2 dump badging "$apk")
printf '%s\n' "$badging" | grep -Fq "package: name='io.github.markon101.transcribe'" || {
    echo "Refusing APK with unexpected package name" >&2
    exit 1
}
printf '%s\n' "$badging" | grep -E '^package:|^launchable-activity:|^native-code:|^minSdkVersion:|^uses-native-library|^targetSdkVersion:'
python scripts/check-apk.py "$apk"
sha256sum "$apk"
