set -eu
apk=/sdcard/Download/AstraVoice-S25-r2.apk
echo "3d57b4be38917cb2bf6b751b35908fd75c5a2218d1467f1d51f2ade4d61c98e8  $apk" | sha256sum -c -
mkdir -p app/src/main/jniLibs/arm64-v8a
unzip -jo "$apk" 'lib/arm64-v8a/libastra*' 'lib/arm64-v8a/libggml*' 'lib/arm64-v8a/libc++_shared.so' -d app/src/main/jniLibs/arm64-v8a
unzip -jo "$apk" assets/v79.bin assets/MOSS-LICENSES.txt -d app/src/main/assets
