# Phone build

## Prerequisites

Work in Termux private storage on ARM64 Android. Use shared storage only for import/export. On SM-S938U we used API 37, 4 KiB pages, JDK 21.0.13.1, Rust/Cargo 1.100.1, Clang 21.1.8 targeting android24, CMake 4.5.1 and Ninja 1.13.2. Leave several GiB free. The first build downloads sources, SDK and Maven dependencies. Keep Termux visible.

```sh
pkg install git clang lld make cmake ninja rust python openjdk-21 unzip
export JAVA_HOME="$PREFIX/lib/jvm/java-21-openjdk"
export ANDROID_HOME="$HOME/android-sdk"
git clone https://github.com/Markon101/android_transcribe_app
cd android_transcribe_app
```

Install the Linux [Android command-line tools](https://developer.android.com/studio#command-tools) so `$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager` and its sibling lib directory exist. Review and accept applicable SDK licenses through sdkmanager. This phone already had command-line tools and accepted licenses. The initial AGP invocation installed Platform 36 and Build Tools 35.0.0 alongside existing 34 and 36.1 platforms.

```sh
scripts/setup-termux.sh
scripts/doctor.sh
scripts/build-apk.sh
scripts/test.sh
```

Setup downloads Termux packages into ignored build/host with apt and extracts them locally. Tested AAPT2 16.0.0.4-4, android-tools 37.0.1, patchelf 0.19.3, libzopfli 1.0.3-5 and fmt 12.2.1. Package versions follow the configured mirror. If a package moved, refresh the apt index. No global SDK tools are replaced. Use `. scripts/env.sh` in a subshell to pick up native adb and aapt2. SDK copies on this phone are x86-64.

`scripts/build-native.sh` fetches pinned source, runs locked release Cargo and Ninja, then stages arm64 libraries and notices under build/phone. The Gradle wrapper uses 8.14.6, AGP 8.13.2, native AAPT2 override, two workers, a 1400 MiB heap and the fdroid debug flavor. Only the phone property skips cargo-ndk. The normal desktop Gradle route retains upstream native building and does not build the MOSS plugins. Avoid the standard flavor unless you want a separate model download.

After the first successful build, `JOBS=2 CARGO_NET_OFFLINE=true scripts/build-apk.sh --offline` reuses local dependencies. Changing profiles regenerates the ZIP to avoid stale padding. Do not run two profile builds simultaneously. Both use `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`. Copy builds you need to keep before switching.

## Local S25 option

Copy `config/example.env` to `config/local.env` and set absolute paths. Shell config is trusted code. MOSS_MODEL is only used for benchmark runs. The default build has no Qwen or Qualcomm dependency.

For an authorized private runtime, follow the [Compute Lab v79 build](https://github.com/Markon101/s25-ultra-compute-lab/blob/5e244e4/docs/hexagon/build-on-phone.md) and [snapshot procedure](https://github.com/Markon101/moss-transcribe.cpp/blob/8b59f08/docs/TERMUX_HTP.md). Set QWEN_ROOT to the NPU-Max checkout including its SDK 6.6.0.0 headers, generated QAIC files and original build objects. Set MOSS_RUNTIME to its matching manifest/include/lib snapshot. Keep both read-only during app integration.

```sh
PRIVATE_HTP=1 scripts/build-apk.sh
cp app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk build/private-s25.apk
scripts/verify-apk.sh build/private-s25.apk
```

The existing QEMU user-mode toolchain under Qwen's .cache/npu ran x86-64 Qualcomm programs when creating those inputs. All app compilation here is native ARM64 or Java. The plugin uses a local host relink and a previously built DSP skeleton. The script verifies snapshot hashes and the source revision and compares the original Hexagon library. The external object cache must be trusted. Use the exact matched build. A missing prerequisite fails the private build. Do not redistribute the private APK or runtime without resolving all SDK and binary rights.

## Install

Use a new filename in Downloads, then tap it in My Files. Keep the same local debug key for updates. Never commit the key. For example, after the default build run

```sh
cp -n app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk /sdcard/Download/AstraVoice-CPU.apk
```

An existing filename is left alone. Check the destination digest. CPU and private profiles update **each other** and both coexist with dev.notune.transcribe. See [installation tests](TESTING.md).
