# Contributing

Read [AGENTS.md](AGENTS.md) and the [handoff](plans/HANDOFF.md). Keep upstream Java package names stable, preserve the transcribe.cpp path and use narrowly scoped commits. Explain any ABI, model routing or scheduler changes. Run the default phone build and scripts/test.sh before submitting a build change. For inference changes use fixed fixtures, compare transcript and timing boundaries and report any untested hardware. Document the command, observed result and next decision in plans/.

Review staged blobs and git diff --cached --check. Keep artifacts, model weights, SDKs, keys and private data local. Never attach a private accelerator build to a public release. The inherited tag workflow uses the desktop cargo-ndk path and needs a separate release review.
