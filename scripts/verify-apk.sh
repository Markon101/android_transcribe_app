#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
apk=${1:-$apk}
java -jar "$ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar" verify --verbose "$apk"
aapt2 dump badging "$apk" | grep -E '^package:|^launchable-activity:|^native-code:|^sdkVersion:|^targetSdkVersion:'
python scripts/check-apk.py "$apk"
sha256sum "$apk"
