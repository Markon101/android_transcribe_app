# Test ladder

Run from the repository root. Keep the SDK and native Termux prerequisites from [BUILD.md](BUILD.md).

1. `scripts/test.sh` checks shell syntax, Cargo release tests, the last APK and unstaged whitespace. Set APK to test a saved build. The typed header test rejects a truncated key or wrong value type.
2. `scripts/verify-apk.sh path/to.apk` checks apksigner, application ID, ZIP entries, DEX, ABI, JNI export, ggml visibility, DT_NEEDED closure, RUNPATH, absence of GGUF and [16 KiB alignment](https://developer.android.com/guide/practices/page-sizes) of uncompressed ZIP entries and ELF LOAD segments. Device pages here are 4096 bytes. API 26 and 16 KiB runtime behavior remain untested.
3. `scripts/check-installed.sh path/to.apk` compares the installed base APK and resolves the launcher if PackageManager access allows. This does not launch the app.
4. [ART harness](BENCHMARKING.md) loads the APK's actual packaged JNI code, supplies an isolated test directory, pushes a fixture twice, checks identical nonempty results and rejects pushes after cleanup. Optional engine-switch control exercises two more runs. The Java test double bypasses the Android activity lifecycle, SAF, MediaCodec, microphone and App.onCreate.
5. On the installed app, open Astra Voice and grant microphone access only for voice tests. Import the pinned Q4 through Models. Share an audio/* WAV from My Files. Verify visible segments, elapsed time and speaker turns. The inherited file screen automatically copies the completed result to the clipboard. Use public audio during testing. Close partway through a long share and check that a new share succeeds.
6. Run the built-in benchmark (same 11 s WAV as the native short fixture), compare Hexagon on/off, and check graph logs for the installed PID. With version code 24, read the graph counters below the benchmark timing directly on screen. Expect a positive number of HTP ops on an accelerated run and zero in CPU mode. Test Try voice input, recognition service, keyboard commit, subtitle consent and a second file after model changes. Record failures separately. Never infer permission success from compilation.

For authorized wireless debugging, pair via Android Developer Options → Wireless debugging → Pair device with pairing code. Use the displayed pairing and connection ports separately. Substitute SERIAL only after checking which device is authorized. Keep pairing codes private. Run in a subshell so native ADB takes precedence.

```sh
. scripts/env.sh
adb pair 127.0.0.1:PAIR_PORT
adb connect 127.0.0.1:CONNECT_PORT
adb devices -l
SERIAL=127.0.0.1:CONNECT_PORT
id=io.github.markon101.transcribe
adb -s "$SERIAL" shell am start -W -n "$id/dev.notune.transcribe.MainActivity"
pid=$(adb -s "$SERIAL" shell pidof -s "$id" | tr -d '\r')
adb -s "$SERIAL" logcat -d --pid="$pid" -s AstraVoice:I '*:S'
```

Substitute the handset serial from adb devices into SERIAL first. For a local APK update use `adb -s "$SERIAL" install -r path/to.apk`. Avoid changing system defaults during smoke tests. Termux logcat under its own UID may show only the harness. Do not count those lines as installed proof.
