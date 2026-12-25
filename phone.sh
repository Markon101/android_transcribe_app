#!/bin/sh
set -eu
host="$HOME/projects/android_transcribe_app/build/host$PREFIX"
export ANDROID_HOME=$PWD/build/sdk GRADLE_USER_HOME=$PWD/.gradle-home LD_LIBRARY_PATH="$host/lib:${LD_LIBRARY_PATH:-$PREFIX/lib}"
sh gradlew --no-daemon --max-workers=2 -Dorg.gradle.native=false -Dorg.gradle.jvmargs=-Xmx1600m -Pandroid.aapt2FromMavenOverride="$host/bin/aapt2" :app:assembleFdroidDebug "$@"
