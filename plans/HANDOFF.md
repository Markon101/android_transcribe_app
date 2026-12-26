# Astra Voice S25 r5 · 2026-12-25

Update to [r4](HANDOFF-r4.md) from 0eb7783. Package
`io.github.markon101.transcribe`, version 1.0.2-astra.5 (29), ARM64 fdroid
debug. The installed r4 (28) has the same signer. The private APK, runtime,
personal dictionary, audio, weights and output logs stay outside Git.
Do not publish release artifacts. The inherited workflow tries to release
a new version on main, so the fork source push uses a CI skip marker after
local verification.

- Shared copy `/sdcard/Download/AstraVoice-S25-r5.apk`
- Workspace copy `../AstraVoice-S25-r5.apk`
- SHA-256 `5461d5e91bd62b8faff32d3265734e6b0f4e6ec1e2b78c74a6f1e7a52c5408c7`

Both copies matched the tested APK byte for byte. r2 through r4 retained.
Installation and visual UI acceptance are still pending.

## Behavior

1. **Recovery.** Both plugins call the [optional MOSS parser](https://github.com/Markon101/moss-transcribe.cpp/blob/a23dc86cc938f50f199e44c4d49d03e1d0b129c3/src/recover_untagged.hpp).
   When strict parsing yields nothing it can recover one nonempty utterance
   with two decimal timestamps inside the clip. No invented speaker. File
   mode retains offsets. Normal tagged output uses the unchanged parser.
   All-zero input exits without a model graph. A failed parse after graph
   work leaves a retryable failure without switching the entire session
   to CPU. Genuine backend failures retain the CPU fallback.
2. **Optional second pass.** Settings → Retry missing MOSS dictation
   is off by default. One same-model attempt adds 400 ms of silence at
   each end only for nonempty audio up to 30 seconds with no usable
   parsed segment after recovery. Applies to dictation, including Android
   recognition requests. No padded retry for timed files, subtitles,
   speed tests, valid output or zero PCM. The switch does not select a
   different model or judge spelling confidence.
3. **Personal dictionary.** Settings → Personal dictionary. Up to 128
   entries, six spoken words each, 64 characters per side. Use a spelling
   on its own or `spoken phrase = preferred spelling`. Test a sample
   phrase locally, enable Review spellings and save. Clear list and Save
   to remove entries. Stored only in private preferences. Never injected
   into a prompt. One proposed change per completed keyboard or panel
   dictation. The user can keep the original, use the spelling or discard.
   Remote recognition clients, files and subtitles do not get suggestions.
   Keyboard reviews skip password, non-text and no-personalized-learning
   fields, plus TV. If focus leaves during review, the original goes to
   the existing pending text mechanism. The dictionary is not updated
   from dictation. Review consequential names, units and numbers manually.
4. **Matching.** Exact spoken aliases take precedence. Approximate matching
   uses banded edit distance on letters, a 0.72 cutoff and a 0.10 margin.
   It skips short terms, numeric spans, common English negations and some
   units. Inputs over 160 words or 1600 characters bypass matching. No
   automatic correction. This is a spelling aid, not clinical validation.
5. **Stereo.** The existing alignment mode reuses first differences and
   channel energy across lag candidates. The optional Steady alignment
   mode smooths those correlations, holds the delay near the estimated
   noise floor and resists small changes. It never mutes quiet samples.
   Check microphone displays the delay change count for either alignment
   mode. Start with a quiet pause. The default Automatic path and saved
   r4 choices remain intact. New screen copy is English.

## Phone build

Use the r3 Termux setup and the existing host tools under
`$HOME/projects/android_transcribe_app/build/host$PREFIX`. Requires the
[MOSS fork](https://github.com/Markon101/moss-transcribe.cpp/tree/termux-htp)
with its submodule initialized. The app build never compiles inside the
working research checkout. It exports commit a23dc86 and the pinned CPU
ggml submodule to build/moss-src. For HTP it verifies the matched private
v79 runtime manifest, includes and libraries. The r4 archive supplies its
matched Android host libraries and DSP skeleton. The first test with the
generic Termux Hexagon library failed ART sphal lookup, then fell back to
CPU. Keep the r4 public dlopen driver and the APK-only library search path.
Do not mix SDK revisions. If an old snapshot is reported, move the prior
build/moss-src aside first.

```sh
git submodule update --init
export MOSS_REPO="$PWD/../fork"
export MOSS_RUNTIME="$MOSS_REPO/.cache/npu-runtime"
export ASTRA_R4=/sdcard/Download/AstraVoice-S25-r4.apk
sh stage-private.sh
sh native-phone.sh
sh phone.sh --offline :app:testFdroidDebugUnitTest --rerun
sh verify-phone.sh
apk=app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
cp -n "$apk" /sdcard/Download/AstraVoice-S25-r5.apk
cmp "$apk" /sdcard/Download/AstraVoice-S25-r5.apk
```

## Evidence and commands

55 unit tests passed without skips. The native retry control checked one
retry, suppression on success, disabled and timed modes, persistent empty
results and thrown backend failures. Both v3 exports, ARM64 dependency
closure, 16 KiB alignment, app identity, certificate and absence of INTERNET
permission verified. XML inspection showed the IME and subtype both using
app_name with Astra Voice in all eight locale configurations.

Use [the research fixtures](https://github.com/Markon101/moss-transcribe.cpp/blob/c5b4094b9f8fbfe898c99662856605040cf60d75/docs/TERMINOLOGY_TRIALS.md)
and existing pilot setup. Run serially in foreground. Each replay needs
a fresh output folder and uses the research memory and foreground watchdog.

```sh
d=../fork/.cache/asr
model=../models/moss-transcribe-q4_0.gguf
python tools/replay_phone.py htp "$model" build/check-htp "$d/drugs/drug-9.wav" "$d/pilot/control-silence.wav" "$d/pilot/39812523-original.wav"
python tools/replay_phone.py cpu "$model" build/check-cpu "$d/drugs/drug-9.wav" "$d/pilot/control-silence.wav" "$d/pilot/39812523-original.wav"
python tools/replay_phone.py htp "$model" build/check-offset "$d/drugs/drug-9.wav" "$d/pilot/39812523-original.wav" --timed-segments
sh tools/review-phone.sh
```

Packaged JNI replay under the Termux UID on SM-S938U, Android SDK 37,
four threads. CPU and HTP emitted identical text on the previously
dropped synthetic clip and the ordinary control. HTP reported 20054 and
17244 HTP operations respectively. Silence returned empty text and zero
graphs. With a 2 s offset the previously missing segment ran from 2.00
to 7.66 s without a speaker. The tagged control retained S01. The
medication spelling was still wrong. Recovery succeeded on the first
pass, so the padded branch was exercised by the native control, not by
that clip. No claim about speed or the installed app namespace.

Saved MOSS Q4 hypotheses were replayed through the packaged Kotlin matcher.
With all 46 synthetic drug names in the dictionary, three were already
exact. There were 32 correct offers, 11 abstentions and no incorrect
offers. With the intended term removed in turn, there was one incorrect
offer. No suggestions on the 14 unrelated human controls and digital
silence. This is an optimistic closed-list test. No reference entries
ship in the app.

On two prior consented 8 s stereo windows the r5 average and original
alignment modes matched saved r4 PCM byte for byte. Steady changed delay
12 and 12 times versus 14 and 13. The final packaged HTP path preserved
all four cued terms on both steady windows. No new microphone capture,
listening comparison or general accuracy claim.

## Remaining installed acceptance

Update in place. Check model selection, keyboard and panel insertion,
declining a suggestion, cancellation, rotating mid-review, switching
fields, permission prompts and microphone routes. Confirm the Samsung
picker and HTP graph counts in the actual app. Keep r4 as the comparison
build. No weights were replaced.
