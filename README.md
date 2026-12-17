# Astra Voice · Android Native Speech Intelligence

On-device Android transcription, built on a Galaxy S25 Ultra in Termux. This fork of [Offline Voice Input](https://github.com/notune/android_transcribe_app) retains the Java app and Rust JNI engine and adds [MOSS Transcribe + Diarize](https://github.com/Markon101/moss-transcribe.cpp). Install ID **io.github.markon101.transcribe** coexists with the original.

The phone build runs without Termux after installation. It has no Internet permission and ships without weights. Use **Models → Import model file** to copy a trusted GGUF into private storage. Start with the [pinned MOSS Q4](https://huggingface.co/mudler/moss-transcribe.cpp-gguf/resolve/54e4bbd17da3f84adf1c1bcf7791b9b9266f741e/moss-transcribe-q4_0.gguf). Verify the [hash](docs/BACKENDS.md) before import. Model links open externally.

- Share audio to Astra Voice. MOSS displays seconds and speaker labels. Labels can restart at a chunk boundary.
- Try voice input, the keyboard or live subtitles for plain text. The underlying Android integrations are inherited. See [device test status](plans/HANDOFF.md) before relying on them.
- The default phone build includes CPU MOSS and transcribe.cpp. A private S25 build can add a matched v79 runtime and a Hexagon toggle. Run the in-app benchmark to see the completed graph counts. A positive HTP count confirms accelerated work on that clip. No Qualcomm binaries, weights or signing material are published here.

## Build on the phone

With [Termux and SDK prerequisites](docs/BUILD.md) installed, run from the project root.

```sh
scripts/setup-termux.sh
scripts/doctor.sh
scripts/build-apk.sh
scripts/test.sh
```

Output is `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`. This is a debug-signed development APK. The [benchmarks](docs/BENCHMARKING.md) exercise packaged libraries through ART under the Termux UID. Installed-app tests are tracked separately.

[Build](docs/BUILD.md) · [Architecture and backends](docs/BACKENDS.md) · [Testing](docs/TESTING.md) · [Plans](plans/README.md) · [Contributor notes](CONTRIBUTING.md) · [Agent guide](AGENTS.md)

## Credits

[Noah Mühl and contributors](https://github.com/notune/android_transcribe_app) created the upstream app, distributed under the [MIT license](LICENSE). [Upstream guide](UPSTREAM.md) preserves the original usage notes, screenshots and desktop workflow. Its store buttons and package-specific commands refer to the original app. Also see [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp), [OpenMOSS](https://github.com/OpenMOSS/MOSS-Transcribe-Diarize), [LocalAI's C++ port](https://github.com/localai-org/moss-transcribe.cpp), [ggml](https://github.com/ggml-org/ggml) and the [S25 Ultra Compute Lab](https://github.com/Markon101/s25-ultra-compute-lab). Model and SDK terms are separate from the app license.
