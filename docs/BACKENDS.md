# Engine decision and execution boundaries

## Keep both engines

The Java UI, IME, RecognitionService, subtitle capture and file decoder feed Rust. Only src/engine.rs needed the transcribe_cpp API in upstream 7abe07a. The upstream transcribe-cpp-sys 0.4.0 MOSS implementation expects stt.moss.* metadata (see src/arch/moss/weights.cpp). The [phone fork](https://github.com/Markon101/moss-transcribe.cpp/tree/8b59f08c33b40d3ca01e1403093cac9c4dafc448) expects mtd.* tensors and tokenizer.tokens. The two ports cannot exchange these checkpoints by renaming files.

The Rust Engine enum wraps Upstream or moss::Session. The latter recognizes a typed general.architecture=moss_transcribe_diarize as the **first** metadata key of GGUF v3, as in both pinned files. Other layouts go to transcribe.cpp. Reordered metadata and arbitrary fine-tunes need more routing tests. The native loader checks its schema. Import only trusted files. The app provides no sandbox against a malformed native model.

| [Pinned conversion](https://huggingface.co/mudler/moss-transcribe.cpp-gguf/tree/54e4bbd17da3f84adf1c1bcf7791b9b9266f741e) | SHA-256 |
| --- | --- |
| moss-transcribe-q4_0.gguf | `571dc83e4dd4567bcf2070151d209454be4f6396d98b590ab92dfb49cddde178` |
| moss-transcribe-q8_0.gguf | `ed6c35d0d527c5d03171c3eb448e2150a42c76a51e3e73aa821e351c3da8307c` |

## Model lifetime and output

ModelsActivity writes settings in filesDir. Model selection, size, modification time, translation, language, CPU preference and thread settings drive reload. Rust shares a resident engine and prioritizes interactive work over subtitles. A second lock serializes all MOSS calls across engine generations because MOSS has a global scheduler. Keep libraries mapped for process lifetime. Weights release with the session. Allocators and device sessions can persist after model changes.

The ABI in native/bridge.cpp exports astra_open, astra_run_v2 and astra_close. Rebuild Rust and both plugins together. The v2 run call also fills three u64 counters for the completed clip. A run receives mono float32 at 16 kHz and borrows the result until the next operation. Rust copies it before unlocking. MOSS uses greedy decoding with a 640-token limit. Its language and translation options are unsupported. The upstream C API reloads some per-clip state and does not report truncation separately. Empty or unparseable output is a run failure. Check dense speech for truncated tails.

Voice and subtitles use plain segment text. File sharing uses AudioFileDecoder and src/transcribe_file.rs. It streams PCM, splits at quiet points within 60 seconds, passes the accumulated sample count plus trimmed leading silence to the parser and displays seconds with speaker labels. Long digital silence advances the timeline. Speaker labels are local to each run. Java progress, partial text and cleanup remain active. Cancellation suppresses late results and stops between runs. There is no interruption inside a running decoder. Upstream file pieces now join with newlines.

## Native isolation

- libandroid_transcribe_app.so owns transcribe.cpp and its ggml. Rust cdylib visibility prevents ggml exports.
- libastra_cpu.so owns the MOSS gitlink ggml eced84c, statically linked PIC. Disable OpenSSL discovery and OpenMP to avoid host dependencies. Both native CPU builds disable GGML_NATIVE and request ARMv8.2-A dotprod and FP16.
- libastra_htp.so is optional. It uses the matched external ggml 717597a and its shared dependencies. The export map limits each plugin to three ABI symbols. All share one packaged libc++_shared.so. No tensor or C++ allocation crosses engines. A real switch to Parakeet and back passed under ART.
- The initial CPU plugin added 1,947,512 uncompressed bytes. The optional HTP build adds about 5 MB of compressed ZIP payload including the skeleton. Resident memory needs independent measurement. See [controls](BENCHMARKING.md).

## Hexagon on this S25

The vendor public library list includes libcdsprpc.so and libOpenCL.so. Both are [optional manifest dependencies](https://developer.android.com/guide/topics/manifest/uses-native-library-element). The original snapshot uses private sphal namespace lookup. In an initial ART run this reported an unavailable namespace API and a failed HTP request. The Rust loader recovered on CPU. The successful route relinks only the host driver with normal dlopen and omits extra system/vendor directories from the ART search path. Both conditions changed. Test the installed namespace independently.

scripts/stage-htp.py normalizes versioned SONAMEs and dependencies in copies. scripts/driver.sh uses the same SDK headers and two prebuilt host objects. App.java extracts v79.bin from the APK into private dsp storage and sets ADSP_LIBRARY_PATH before model loading. No Termux paths or SDK installation are required at runtime. A CPU APK never stages the skeleton. Models offers an opt-out when provisioning succeeds. Ready indicates initialization. A successful accelerated run also requires nonzero scheduled HTP work. Check the **last** graph log for CPU fallback. A load failure or null HTP result retries on CPU. Native crashes cannot be recovered this way. CPU-only selection is explicit, and a previous accelerator session may still reserve memory. MOSS initialization is process-wide, so changes to host thread count in HTP mode may require a process restart.

The HTP profile uses 768-row tiles, 512-channel conv tiles, approximate GELU, fused attention, packed projections, host gather and argmax. The CPU retains the vocabulary projection. See [Compute Lab placement and limitations](https://github.com/Markon101/s25-ultra-compute-lab/blob/5e244e4/docs/hexagon/moss.md). OpenCL registration is a runtime dependency. No GPU mode is offered. Historical GPU vocabulary discrepancies and timeouts warrant a separate correctness experiment before automatic selection.
