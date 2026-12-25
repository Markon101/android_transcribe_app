set -eu
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
host=$HOME/projects/android_transcribe_app/build/host$PREFIX
cert() {
    java -jar build/sdk/build-tools/36.0.0/lib/apksigner.jar verify --print-certs "$1" >build/cert.txt
    grep 'certificate SHA-256 digest:' build/cert.txt
}
installed=$(pm path io.github.markon101.transcribe | sed -n '1s/^package://p')
old=$(cert "$installed")
new=$(cert "$apk")
echo "$new"
test -n "$new" && test "$old" = "$new" || exit 1
for file in "$installed" "$apk"; do
    LD_LIBRARY_PATH=$host/lib "$host/bin/aapt2" dump badging "$file" >build/info.txt
    grep "^package: name='io.github.markon101.transcribe'" build/info.txt
done
grep "versionCode='27'" build/info.txt >/dev/null
grep -E '^application-label:|^native-code:' build/info.txt
if grep -q 'android.permission.INTERNET' build/info.txt; then exit 1; fi
EXPECT_HTP=1 python check-apk.py "$apk"
sha256sum "$apk"
