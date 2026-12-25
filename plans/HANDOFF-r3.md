# Astra Voice S25 r3 · 2026-12-25

Local private merge of 14e3c6a and notune/android_transcribe_app ab5aa9f. See HANDOFF-r2.md for historical evidence. Upstream replaced the Java/Rust app with Kotlin Compose and C++. Use this checkout for r3. The sibling android_transcribe_app remains at r2. Upstream README and CI describe the original distribution. Do not publish private runtime artifacts or run release workflows for this build.

## Rebuild from this Termux checkout

Keep the r2 APK in Downloads for the pinned private plugins. Requires the existing sibling build/host tools, JDK 21, Termux Clang, CMake, Ninja, patch and the local SDK under build/sdk (platforms;android-37.2 and build-tools;36.0.0).

```sh
git submodule update --init
sh stage-private.sh
sh native-phone.sh
sh phone.sh --offline :app:testFdroidDebugUnitTest
sh verify-phone.sh
cp -n app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk /sdcard/Download/AstraVoice-S25-r3.apk
sha256sum /sdcard/Download/AstraVoice-S25-r3.apk
```

## Evidence

Version 1.0.2-astra.3 (27), installed 23, io.github.markon101.transcribe with matching signer. APK SHA-256 60b31424a9eca6fc15508ca932046f32d74d89b2e86695fcfbbd37914d8be5ce. Verified workspace copy ../AstraVoice-S25-r3.apk. Shared Downloads copy verified by matching SHA-256 after explicit permission. Previous APK retained. 40 unit tests passed. Mixed ABI draft excluded. Final ten ARM64 libraries passed dependency and alignment checks. ART required a read-only APK copy and reported engine 0.6.0 and the MOSS Q4 header via packaged Native.inspect. No model inference or benchmark run.

## Device checks pending

Update in place and check the new launcher, model migration, keyboard and subtitles. If necessary import moss-transcribe-q4_0.gguf from Downloads. MOSS Hexagon defaults on unless previously disabled. Restart after toggling. Check the speed test for HTP ops, CPU fallback is possible. MOSS file times are approximate within segments where silence was removed, speaker IDs may restart. Verify a shared recording, model import and live input before relying on this build.
