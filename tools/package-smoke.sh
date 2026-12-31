#!/bin/sh
# Use class files only at compile time. ART must load app classes from the APK.
set -eu
cd "$(dirname "$0")/.."
sdk=build/sdk
jar="$sdk/platforms/android-37.2/android.jar"
classes=app/build/intermediates/built_in_kotlinc/fdroidDebug/compileFdroidDebugKotlin/classes
cache=.gradle-home/caches/modules-2/files-2.1
classpath="$jar:$classes"
kotlin=$(awk -F '"' '/^kotlin = "/ {print $2; exit}' gradle/libs.versions.toml)
coroutines=$(awk -F '"' '/^coroutines = "/ {print $2; exit}' gradle/libs.versions.toml)
for lib in "$cache"/org.jetbrains.kotlin/kotlin-stdlib/"$kotlin"/*/kotlin-stdlib-*.jar \
           "$cache"/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/"$coroutines"/*/*.jar; do
    test -f "$lib"
    classpath="$classpath:$lib"
done
d=$(mktemp -d "$PWD/build/package-smoke.XXXXXX")
trap 'rm -rf -- "$d"' EXIT
javac --release 11 -cp "$classpath" -d "$d" tools/PackageSmoke.java
java -Xmx384m -cp "$sdk/build-tools/36.0.0/lib/d8.jar" com.android.tools.r8.D8 \
    --lib "$jar" --min-api 30 --output "$d" "$d/PackageSmoke.class"
cp "${1:-app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk}" "$d/test.apk"
chmod 400 "$d/test.apk" "$d/classes.dex"
CLASSPATH="$d/classes.dex:$d/test.apk" /system/bin/app_process64 /system/bin PackageSmoke "$d"
