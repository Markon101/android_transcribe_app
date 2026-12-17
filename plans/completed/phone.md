# First phone build and MOSS integration · 2026-12-17

Objective: preserve the upstream app while building and testing an independent ARM64 APK entirely from Termux.

| Check | Outcome |
| --- | --- |
| Source | Public fork from notune/android_transcribe_app 7abe07a. Existing lab 5e244e4 and MOSS termux-htp 8b59f08 were clean. Avoid any edits there. |
| Java build | SDK AAPT2 and adb were x86-64. Project-local ARM64 tools, wrapper 8.14.6 and AGP succeeded. First parallel Java-only package had no JNI, correctly rejected by the verifier. |
| Native build | Oboe requested missing libc++_static. Enabled cpal oboe-shared-stdcxx. ARM architecture alone left -mcpu=native+i8mm variants. Explicit GGML_NATIVE=OFF produced -march=armv8.2-a+dotprod+fp16. Removed Termux RUNPATHs. |
| Control | 76ed394 signed arm64 upstream engine APK, 14,461,527 bytes. SHA-256 `00be36d3ada207c8602068e150c535815871739255517982de1559cdf9d44984`. |
| Integration | f06400a CPU plugin plus optional private HTP. CPU fallback recovered on sphal failure. Public FastRPC dlopen path passed real MOSS graph tests. See [backend decision](../../docs/BACKENDS.md). |
| Verification | f391106 harness and profile checks. The first incremental CPU-after-HTP ZIP retained padding. Fresh profile packaging reduced 20,595,576 to 15,269,380 bytes. Verified CPU archive with Gradle offline. |
| Deployment | Installed S25 APK verified byte for byte. Original app still installed. Android resolved MainActivity and reported an existing task brought forward. |

[Commands](../../docs/BUILD.md) · [ART tests](../../docs/BENCHMARKING.md) · [remaining device tests](../active/device.md)

Version code 24 at 465db84 adds on-screen placement via the benchmark callback. Offline rebuilds passed for both profiles. The private r2 update has the same certificate as the installed first build. The default CPU r2 archive measured 15,285,416 bytes and private S25 r2 measured 20,318,257 bytes. The app benchmark callback was exercised under ART via --ui. See the handoff for installation status.
