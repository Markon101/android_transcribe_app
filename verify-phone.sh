set -eu
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
host=$HOME/projects/android_transcribe_app/build/host$PREFIX
cert() {
    java -jar build/sdk/build-tools/36.0.0/lib/apksigner.jar verify --print-certs "$1" >build/cert.txt
    grep 'certificate SHA-256 digest:' build/cert.txt
}
installed=$(/system/bin/pm path io.github.markon101.transcribe 2>/dev/null || pm path io.github.markon101.transcribe)
installed=$(printf '%s\n' "$installed" | sed -n '1s/^package://p')
old=$(cert "$installed")
new=$(cert "$apk")
echo "$new"
test -n "$new" && test "$old" = "$new" || exit 1
for file in "$installed" "$apk"; do
    LD_LIBRARY_PATH=$host/lib "$host/bin/aapt2" dump badging "$file" >build/info.txt
    grep "^package: name='io.github.markon101.transcribe'" build/info.txt
done
grep "versionCode='31'" build/info.txt >/dev/null
grep -E '^application-label:|^native-code:' build/info.txt
if grep -q 'android.permission.INTERNET' build/info.txt; then exit 1; fi
for mode in htp cpu; do
    unzip -p "$apk" "lib/arm64-v8a/libastra_$mode.so" >build/verify-plugin.so
    llvm-nm -D --defined-only build/verify-plugin.so | grep -q ' astra_run_v3$'
done
rm -f build/verify-plugin.so
clang++ -std=c++17 -Wall -Wextra native/test_attempt.cpp -o build/test-attempt
build/test-attempt
EXPECT_HTP=1 python check-apk.py "$apk"
sha256sum "$apk"
