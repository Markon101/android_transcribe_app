# Astra Voice S25 r4 · 2026-12-25

Source update to [r3](HANDOFF-r3.md). The S25 runtime and signed APK stay private.
Same package io.github.markon101.transcribe, 1.0.2-astra.4 (28). The
previous installed version was 27. The built and shared APKs were identical.

- /sdcard/Download/AstraVoice-S25-r4.apk
- ../AstraVoice-S25-r4.apk
- SHA-256 b1441f4c6527f14b24eb8fe0e47ec49ca850bc231428fccc947d487ae2804574

Both the IME service and the voice subtype reference app_name, Astra Voice
in all eight resource configurations. The package, service class and subtype
ID are unchanged. Install as an update to retain models and settings.
No new permissions. No private plugin publication or release workflow.

## Microphone controls

Open Settings → Microphone. The selection takes effect on the next microphone
dictation, including the keyboard, panel and recognition service. Audio from
files, external descriptors and playback subtitles bypass this path.

- Automatic preserves the original 16 kHz mono voice-recognition source and
  standard mic fallback. All app processing is off by default.
- Standard mic selects MIC at 16 kHz mono. Stereo mic, Camcorder and
  Unprocessed request 48 kHz PCM16 stereo. Explicit modes do not retry
  another source. If a route fails, restore defaults. Android controls
  physical routing and can still process the stream.
- Stereo choices include equal average, individual channel and experimental
  time alignment. Alignment estimates normalized first-difference correlation
  up to ±22 samples over 20 ms blocks. Two matching estimates above the
  threshold trigger a change with a 5 ms fade. A fixed 22-sample delay
  keeps both directions causal. The existing windowed sinc resampler then
  produces 16 kHz mono. Channel order does not identify a physical port.
- Optional 80 Hz high-pass and ±12 dB gain act on microphone PCM before
  speech detection. Boost can clip. Check microphone captures about two
  seconds to RAM, reports source, rate, channel count, active microphone
  metadata when available, channel differences and output peak, then closes.
  No playback, transcription or audio file. New screen copy is English.
- No motion tracking, automatic drug-name correction, vocabulary injection
  or additional models. The separate research runner repeated vocabulary
  hints on silence. Preserve unprompted dictation.

## Rebuild and verify

Keep the r3 private runtime and phone toolchain described in HANDOFF-r3.md.
The native plugins did not change. From the app root on this device

```sh
sh phone.sh --offline :app:testFdroidDebugUnitTest
sh verify-phone.sh
sh build/probe.sh
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
host="$HOME/projects/android_transcribe_app/build/host$PREFIX"
LD_LIBRARY_PATH="$host/lib:$PREFIX/lib" "$host/bin/aapt2" dump xmltree "$apk" --file AndroidManifest.xml | grep -B2 RustInputMethodService
LD_LIBRARY_PATH="$host/lib:$PREFIX/lib" "$host/bin/aapt2" dump xmltree "$apk" --file res/xml/voice_keyboard.xml
LD_LIBRARY_PATH="$host/lib:$PREFIX/lib" "$host/bin/aapt2" dump resources "$apk" | grep -A8 ' string/app_name'
cp -n "$apk" /sdcard/Download/AstraVoice-S25-r4.apk
cmp "$apk" /sdcard/Download/AstraVoice-S25-r4.apk
```

47 unit tests passed including seven processing checks. Signing certificate
matched the installed APK, all ten ARM64 libraries passed dependency and
alignment checks, no INTERNET permission. Packaged ART header probe reported
engine 0.6.0 and MOSS Q4. The service and subtype labels both resolved to
resource 0x7f0a0006 in this build.

## Phone evidence and limits

SM-S938U, SDK 37. A short AudioRecord index-mask probe under Termux
requested 2, 3 and 4 channels at 48 kHz from MIC, CAMCORDER and
UNPROCESSED. Every stream opened. Channels beyond the first pair had
zero nonzero samples across 24000 frames each. No direct raw array was
established. The temporary harness under build/r4routes used an ART process
to run the APK's MicStream with AudioRecord (32 × 512 output samples per
mode, no saved live audio). All five modes delivered nonzero signals.
MIC stereo and CAMCORDER reported two active microphones, UNPROCESSED one.
All reported processed mappings. Two earlier consented stereo speech windows
were replayed through the APK mixer and resampler. The separately installed
research CLI with AISpeech Q8 recovered the four expected terms on both
windows under both average and alignment. No accuracy advantage established.
Keep private recording derivatives under ignored build storage.

## Installed acceptance

The installed base APK matched the r4 SHA-256 above. The user reported stable
operation and successful dictation with Unprocessed, despite its lower input
level. Stereo was subjectively preferable to mono and probably to Unprocessed.
This is a field observation, not a matched accuracy or volume comparison.
Keep Automatic as the default. Preserve r4 as the control for the next
microphone experiment. Visual confirmation of the Samsung picker label and
headset route tests remain open. The Android microphone support property
and reported mappings cannot establish hardware bypass.
