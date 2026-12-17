# Android Native Speech Intelligence

Start with [handoff](plans/HANDOFF.md), [build](docs/BUILD.md) and [backend boundaries](docs/BACKENDS.md).
Read git status and inspect pending changes before editing. Work from the repository root in app-private storage.

- Java UI, Android services and audio decoding live in app/src/main/java/dev/notune/transcribe. Keep the Java namespace and Rust JNI names synchronized. The install ID is separate.
- Rust src/engine.rs owns model selection, queues and resident inference. Trace callers through transcribe_file.rs, voice_session.rs, recog_service.rs and subtitle.rs.
- Use scripts/doctor.sh, scripts/build-apk.sh and scripts/verify-apk.sh. Keep the phone build incremental. The Gradle fdroid flavor avoids the bundled Parakeet download.
- Keep sibling research checkouts unchanged. Pin native inputs. Never mix headers or libraries across ggml revisions. Review ELF dependencies, symbol visibility and alignment.
- Keep config/local.env, scripts/local/, build/, runs/, keys, SDK/runtime binaries, weights, recordings and private transcripts out of commits. Review staged files before publishing.
- Distinguish archive checks, shell execution, installed-app tests and graph placement. Check foreground, memory, worker affinity and other workloads before benchmarking. Record failures and missing readings.
- Update plans/HANDOFF.md with evidence, blockers and the next runnable step. Archive completed plans. Retain upstream attribution.
