# Astra Voice · r7 integration review · 2026-12-31

This branch builds r7 with the fixes from main. The installed app and
this review build share version code 31 and have different APK hashes.
See the [verification table](#follow-up-verification-and-r7-reconciliation).
The r5 build and downgrade warning below refer to main.

The streaming source and seven streaming tests were copied from the
local research checkout based on `3569cc3`. Live text defaults to Off.
Hybrid shows previews and commits clauses at pauses. Pause mode skips
preview passes. Before release, test both modes, editor focus changes
and cancellation on an isolated device. Rebuild with a new version code
for any future release.

---

# Astra Voice · r5 source review · 2026-12-31

**The installed phone is ahead of GitHub.** PackageManager and AAPT2 showed
`io.github.markon101.transcribe` version 1.0.2-astra.7 (31). This checkout
targets 1.0.2-astra.5 (29). Keep r7 installed. The local test APK would be
a downgrade. No app install, release, microphone capture or model run was
part of this review. The original r5 build record follows below.

## What changed

The clean r2 checkout at `14e3c6a` fast-forwarded 15 commits to
[the fork's r5](https://github.com/Markon101/android_transcribe_app/commit/4a5b9be77700bf8a8d0a8bca78f6e0e30993a5e4).
The app now uses Kotlin, Compose and C++. The old Java callbacks and Rust
engine were removed in the rewrite. An unverified r2 patch for recognition
service context, microphone readiness and cancellation is saved locally in
`build/r2-recognition-cancel.patch`. The r2 build was stopped on switching
to r5. Do not apply that patch to r5.

The [upstream comparison](https://github.com/notune/android_transcribe_app/compare/ab5aa9f...e0011c4)
had three commits after the common base. Only one changed app behavior.
Applied [notune's 3ec04b9](https://github.com/notune/android_transcribe_app/commit/3ec04b93fcf49ae7467dd363fb6c7025fbee3f31)
and its Android test locally. The v1.0.3 release metadata (`20d673f`) and
F-Droid badge (`e0011c4`) were left upstream. A selective patch does not
advance the merge base. Check equivalent patches on the next sync.

| Symptom | Fix and evidence |
| --- | --- |
| Home and Subtitles still requested a model after import, or showed one after deletion | MainActivity observes the selected model ID and refreshes setup immediately. Upstream ModelTest covers adding the first model and losing the last. |
| Opening Settings could crash after an incremental build | Ported Settings.Value and the APK linkage check from the separate local commit `3569cc3`. A nested class receives preferences explicitly. Stored keys and defaults are unchanged. The new checker rejected the original r5 archive with an unresolved `Settings$Value.$stable` in classes14.dex. |
| Some provider streams rejected valid models | ModelImport uses the descriptor's own stream for offsets and lengths and gathers the full four-byte GGUF header across short reads. Tests cover one-byte reads, truncated and empty inputs. |
| Recognition from another app could lose the final resampled audio | DescriptorInput drains the filter once before padding the last block. Tests cover a 48 kHz stream ending exactly on a block boundary, repeated EOF, empty input and 16 kHz passthrough. |

The r5 ignore rules now also protect leftover r2 private inputs, runs,
Cargo output, model files and packages. No sibling checkout was modified.

## Recheck this workspace

The local SDK 37.2 and Gradle 9.9.4 dependencies were copied from the
existing phone build cache. The native submodule is pinned at `fcdf11ce`.
The unchanged ARM64 JNI libraries and DSP payload were staged from the
original private r5 APK after matching its SHA-256 below. Gradle supplies
the AndroidX graphics library. No native engine was rebuilt. For a fresh
source build, use the original recipe below with absolute paths. Keep r2's
existing build/moss-src, build/cpu and build/htp separate from r5's build
directories to avoid mixing ggml revisions.

```sh
git status -sb
git fetch --no-tags upstream main
git log --oneline --cherry-pick --right-only HEAD...upstream/main
git submodule status
sh phone.sh --offline :app:testFdroidDebugUnitTest --rerun :app:assembleFdroidDebugAndroidTest
sh verify-phone.sh
sh tools/package-smoke.sh
git diff --check HEAD
```

## Verification for this review

- All 58 JVM tests passed, including the three new stream tests. No skips.
  See `app/build/test-results/testFdroidDebugUnitTest/`.
- `sh verify-phone.sh` passed. The signing certificate matched installed r7.
  The APK had no INTERNET permission. The checker accepted 16 DEX files,
  789 app classes, both v3 plugin exports and 10 aligned ARM64 libraries.
  The native retry control passed. The 10 libraries and v79.bin matched
  the original r5 APK byte for byte.
- Local review build at `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`
  had SHA-256 `590075fc2c0324ec2c61706214aae30456db2855639897a7193ced4dee7885eb`.
  Build and verification logs are in `build/review-*.log`. AAPT2 logged
  resource ID lookup diagnostics during processing. Assembly succeeded.
- The upstream fix and test match the original commit's stable patch ID
  `fba5e1c260ae3e311f0fc3bc6633ed828e82d0dc`.
- The first offline Android test compile lacked the runner, JUnit extension
  and UI Automator. `sh phone.sh :app:compileFdroidDebugAndroidTestKotlin`
  fetched the declared dependencies and compiled the tests successfully.

## Follow-up verification and r7 reconciliation

The remote heads still matched `4a5b9be` and `e0011c4` on 2026-12-31.
Local commit `7220121` preserves upstream authorship. Git's patch comparison
now lists only the two upstream distribution changes. Commit `1b83ee4`
contains the remaining fixes. No push or release was made.

The installed APK matched the saved r7 SHA-256
`4b4a58af1e2aa29c05953782b902e8ce23735b2b57181cf78b24ba9e34917e84`.
The separate local branch `review/r7-fixes` combines the fixes with the
r7 streaming source and tests from the research checkout. Streaming
remains off by default. Its worktree is under `build/review-r7` and uses
the same SDK and dependency cache. Run builds serially. The branch keeps
the source even if the ignored build directory is later cleaned.

| Local build | JVM tests | App DEX classes | APK SHA-256 |
| --- | --- | --- | --- |
| r5 with fixes on main | 58 passed | 789 | `590075fc2c0324ec2c61706214aae30456db2855639897a7193ced4dee7885eb` |
| r7 with fixes on review/r7-fixes | 65 passed | 810 | `ad1cd38034c59de83e7d37181a2dc8a752e2d69e27441751f73d410ed88f2ad0` |

Neither suite skipped tests. Both app and instrumentation APKs assembled.
Both app APKs passed `verify-phone.sh`. The ten libraries and DSP payload
matched the installed r7 archive byte for byte. The r7 review APK retains
version code 31 for local verification only. No new version was released.

`sh tools/package-smoke.sh` loads the built app DEX under Termux ART using
a temporary directory and synthetic data. Both APKs passed Settings field
linkage and default reads, a bounded Android asset descriptor, first and
last model selection changes, and 48 kHz stereo descriptor input through
the last resampled block and repeated EOF. No model was loaded. The
harness bypasses the activity lifecycle, Android picker and real editor.

## Next device check

ADB listed no devices. Use a separate disposable ARM64 test device with the fdroid debug build and
no installed models. The instrumentation setup resets test state. Supply
`/data/local/tmp/whisper-tiny-Q8_0.gguf` and run the single regression
below from the project root with the authorized test device selected.
Keep the everyday r7 installation and the separate research checkout intact.
A second Android user on the same phone shares the installed package version.

```sh
sh phone.sh --offline :app:connectedFdroidDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.notune.transcribe.ModelTest#startPageNoticesTheFirstModelAndTheLoss
```

Check Subtitles before and after that transition, Settings on cold start,
a real document-provider import, and end-of-stream recognition. Installed
UI behavior and graph placement remain unverified for this build. For r7, also exercise the keyboard in a regular text field and
a terminal, cancel a draft, and switch fields mid-dictation. Use the
review branch for those tests. Never distribute the private runtime.

---

# Original r5 build record · 2026-12-25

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
