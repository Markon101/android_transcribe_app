#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
scripts/build-native.sh
. scripts/env.sh
# Start with a fresh archive when changing profiles. Incremental ZIP writes
# otherwise retain padding from the previous plugin set.
if [ "$(cat build/last-apk-profile 2>/dev/null || true)" != "${PRIVATE_HTP:-0}" ]; then
    rm -f "$apk"
fi
sh gradlew --no-daemon --max-workers=2 -Dorg.gradle.native=false \
    -Dorg.gradle.jvmargs=-Xmx1400m -PtermuxPrebuilt \
    -Pandroid.aapt2FromMavenOverride="$(command -v aapt2)" :app:assembleFdroidDebug "$@"
EXPECT_HTP="${PRIVATE_HTP:-0}" scripts/verify-apk.sh "$apk"
printf "%s\n" "${PRIVATE_HTP:-0}" >build/last-apk-profile
