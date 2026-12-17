#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
scripts/build-native.sh
. scripts/env.sh
sh gradlew --no-daemon --max-workers=2 -Dorg.gradle.native=false \
    -Dorg.gradle.jvmargs=-Xmx1400m -PtermuxPrebuilt \
    -Pandroid.aapt2FromMavenOverride="$(command -v aapt2)" :app:assembleFdroidDebug "$@"
exec scripts/verify-apk.sh "$apk"
