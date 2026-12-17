# Packaged JNI experiments · 2026-12-17

## Replay

Use a trusted local GGUF and the debug APK you intend to measure. Select a fresh process per backend and run in the foreground for comparative measurements. Check memory, allowed CPU list, cpuset, charging, screen and starting temperatures. Avoid other inference. The harness records background trials too, so check groups and masks before interpreting results.

```sh
export MOSS_MODEL="$HOME/models/moss-transcribe-q4_0.gguf"
export APK=build/private-s25.apk
scripts/benchmark.sh htp --ui
scripts/benchmark.sh htp --long
scripts/benchmark.sh htp --upstream /path/to/compatible-parakeet.gguf
curl -fL https://raw.githubusercontent.com/handy-computer/transcribe.cpp/5700f127e38dd53c4735ea23ef743b4b538eacd4/samples/fleurs-en.wav -o build/fleurs-en.wav
echo "7835bd6ffb54ce38a2a9bcde3905ba424faed94d50a474f21a9cbe9209b869df  build/fleurs-en.wav" | sha256sum -c -
scripts/benchmark.sh htp --second build/fleurs-en.wav
scripts/benchmark.sh cpu --second build/fleurs-en.wav
```

Omit --ui for the first build. --ui adds a benchmark callback test without rendering an activity. The HTP command requires the private build. --second appends 500 ms silence and a second mono 16 kHz PCM16 WAV. Use short fixtures within a single 60 s window. This test uses [Google FLEURS en_us test 1904](https://github.com/handy-computer/transcribe.cpp/blob/5700f127e38dd53c4735ea23ef743b4b538eacd4/samples/README.md), CC BY 4.0, concatenated after the bundled JFK sample. The WAVs remain local.

Each runs/ directory contains input hashes, ART logs with transcripts and native stage timers, worker samples and a summary after successful assertions. Protect these directories like the source audio. Check identical PCM and model hashes. Compare the ordered segment lines and their hash. For quantization changes, compare words, speaker order and times separately. A valid summary requires the requested placement on every MOSS run. The test rejects silent fallback in the HTP arm.

## First APK controls

SM-S938U Android API 37, 4 KiB pages. Private APK from f06400a, SHA-256 `e4a73c5fa73f1ef6417832394103b5cb56ea22fcb47c04850358be5b436ec949`. Test Java code in app_process64 loaded JNI libraries directly from APK!/lib/arm64-v8a and staged only the CDSP asset. These are **background ART measurements under the Termux UID**. The installed app has its own UID, namespace and permissions. Each row includes two consecutive identical-output runs, with no preliminary inference. File JNI wall time includes input copying, speech trimming, inference and text callback. Separate load time runs from initNative to Ready, excluding process startup. OS page cache was uncontrolled.

| Input and mode | Load ms | First / warm s | RTF first / warm | × realtime | HTP ops each | Peak sampled ART RSS KiB |
| --- | ---: | --- | --- | --- | ---: | ---: |
| 22.06 s Q4 HTP | 549 | 4.711 / 4.704 | .214 / .213 | 4.68 / 4.69 | 81,874 | 360,152 |
| 22.06 s Q4 CPU | 834 | 29.849 / 28.717 | 1.353 / 1.302 | 0.74 / 0.77 | 0 | 1,019,736 |
| 22.06 s Q8 HTP | 1,311 | 5.534 / 5.650 | .251 / .256 | 3.99 / 3.90 | 90,866 | 440,172 |
| 44 s Q4 HTP | 515 | 9.933 / 10.098 | .226 / .229 | 4.43 / 4.36 | 166,465 | 375,860 |

Q4 two-speaker controls used PCM SHA-256 `d12e6a6f55df978203709eef1df7f542baa812c3a6837a689992e9eaff6f9788`, 4 requested CPU threads and greedy 640-token cap. Schedulers and kernels differ. HTP also enables approximate GELU, flash attention and packed projections. Q4 produced six identical segments, including punctuation, both speakers and every displayed timestamp across all four passes. The second speaker began at 12.46 s. Combined two-pass line digest `c01b22bcf2b1475bba30fffe28767440433a2f06276ee24534c1f16e33c07054`. Q8 HTP retained words and speaker order with seven segments, splitting after “However,” and moving the speaker change to 12.48 s. These are consistency checks on a constructed sequence. Overlapping speakers, accuracy against annotated boundaries and identification across chunks remain open.

Warm Q4 stage timings on that input in ms follow. The decoder's vocabulary stage remains on CPU. The scheduler reported 290 graphs, 81,874 HTP ops including 4,056 flash ops, 146 CPU ops and 149 splits. Counts represent graph placement on completed execution, not time shares. CPU-only node counting includes a different set of graph nodes.

| Mode | Mel | Whisper | Adaptor | Prefill | Decode | Vocabulary |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| HTP | 146.6 | 1176.5 | 2.7 | 197.7 | 1986.8 | 1014.5 |
| CPU | 509.6 | 16979.3 | 57.9 | 3345.8 | 6656.1 | 996.5 |

The paired Q4 workers stayed in /moderate with CPU masks 0,1,4,5 at sampled points (114 HTP and 596 CPU samples, roughly 100 ms spacing). Raw battery readings went 34600 → 34600 on HTP and 34600 → 35000 on CPU. Peak raw cpu-0-0-0 readings were 72600 and 102300 respectively. Monitoring and native logging add overhead. Sampling can miss spikes and excludes DSP allocations. Display, charging, ambient temperature and other system load were uncontrolled. Use these as scoped observations. A fresh foreground alternating-order study and sustained thermal runs are still needed.

The 44 s file retained all four repetitions in twelve segments. Separately, the same ART process ran 11 s Q4 HTP twice, loaded the existing Underdog Bark 3.0 Q8 Parakeet model (SHA-256 `4090b9da6987e5e01b5bbdb748dd7e8f075ca801e11df995979219bd90b9c4b7`), transcribed plain text, then reloaded MOSS with identical timed output and 40,848 HTP operations. Peak sampled process RSS reached 1,405,036 KiB during the switch test. The separate CPU APK also completed two repeated short transcriptions with zero HTP ops.

See the [lab methodology](https://github.com/Markon101/s25-ultra-compute-lab/blob/5e244e4/docs/methodology.md) and [MOSS CPU audit](https://github.com/Markon101/moss-transcribe.cpp/blob/8b59f08/docs/ANDROID_CPU_AUDIT.md) for controls and prior experiments.

## Version 24 diagnostics

The updated private APK at 465db84 was built offline. On the 11 s Q4 input the ART harness returned identical file text twice and the real benchmark JNI callback reported 144 graphs, 40,848 HTP operations and 73 CPU nodes in 3.167 s. File push and finish took 3.052 and 3.130 s. Startup to Ready was 651 ms. This tests the callback string delivered to the Java test double. Confirm the installed UI separately.

[Machine-readable results](art-results.json) include hashes, first and warm wall times, graph counts, stages, sampled masks and raw sensor ranges. Units for load and inference are milliseconds, RTF is inference time divided by clip duration, and speed is its reciprocal. For the switch test the third inference is upstream and the MOSS-only arrays omit it. The UI check adds a third MOSS pass recorded separately as benchmark_callback_ms.

The separate version 24 CPU APK returned the same two-pass short file digest as the accelerated build. Its benchmark callback reported 215 graphs, zero HTP operations and 80,605 CPU nodes in 26.117 s under /moderate. File runs took 24.462 and 26.958 s. This large background CPU cost matters when acceleration is unavailable.
