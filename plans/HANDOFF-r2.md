# Handoff · 2026-12-17

**Astra Voice** builds from the S25 Ultra itself. Read [build](../docs/BUILD.md), [backends](../docs/BACKENDS.md) and [test scope](../docs/TESTING.md). The original Android milestone is f06400a. f391106 added the ART harness and profile checks. The current app build is 465db84 (version code 24). No changes to the working MOSS, Qwen or Compute Lab repositories.

## Current device state

- App ID io.github.markon101.transcribe, separate from installed dev.notune.transcribe. The Java component namespace intentionally stays dev.notune.transcribe. The second build updates the inherited help labels.
- **Use the update** `/sdcard/Download/AstraVoice-S25-r2.apk` (version 0.2.3-astra.2). SHA-256 `3d57b4be38917cb2bf6b751b35908fd75c5a2218d1467f1d51f2ade4d61c98e8`. Same local signer and app ID, new benchmark counters. Installation of this update is unconfirmed. The saved copy build/AstraVoice-S25-latest.apk changes on the next local wrapper build.
- First private development build in `/sdcard/Download/AstraVoice-S25.apk` and `build/AstraVoice-S25.apk`. SHA-256 `e4a73c5fa73f1ef6417832394103b5cb56ea22fcb47c04850358be5b436ec949`. Installed base.apk matched this file. Android reported an existing task brought forward. A fresh cold start and UI state were not observed directly.
- Pinned Q4 file copied to Downloads for import. The app makes its own private copy. No weights in the APK. No private binaries in Git. Do not distribute the S25 artifact.
- The normal Gradle path is overwritten on each build. Use the saved S25 path above for installed checks. Local config sets MOSS_MODEL, MOSS_RUNTIME and QWEN_ROOT. Ignored scripts/local/s25.sh wraps PRIVATE_HTP=1 scripts/build-apk.sh and saves build/AstraVoice-S25-latest.apk.
- ART under Termux UID passed CPU and HTP transcription, repeated loads, two speaker control, Q8, switching to upstream Parakeet and back. See [measurements](../docs/BENCHMARKING.md). Local evidence is under runs/ and build/. Preserve it before cleanup.
- ADB devices was empty. Android denied run-as and dumpsys activity from the ordinary Termux UID. Local logcat includes the harness, so use a PID-filtered installed log with an authorized debugger.

## Resume here

```sh
git status -sb
scripts/doctor.sh
scripts/check-installed.sh build/AstraVoice-S25.apk
APK=/sdcard/Download/AstraVoice-S25-r2.apk scripts/test.sh
```

Continue [installed acceptance](active/device.md) first. No need to rebuild before checking the existing install. Record model import, actual installed graph logs, audio input, cancellation, permission flows, keyboard and subtitles. Keep device pairing manual. Without a debug connection, use the new benchmark counters in version 24. If the installed check fails, retry it with the r2 file and confirm the current digest before drawing conclusions. Do not count OpenCL discovery as GPU execution.
