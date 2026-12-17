# Engineering workspace

Read [HANDOFF.md](HANDOFF.md) for the latest milestone, [active/device.md](active/device.md) for the next acceptance run and [completed/phone.md](completed/phone.md) for the build history. Keep one active file per independent objective. Include evidence, acceptance checks, exact commands, risks and a next action. Move finished work to completed and refresh the handoff.

## Roadmap

1. Verify installed microphone, shares, HTP and recovery without a Termux process. Check the version 24 benchmark counters, then consider per-file diagnostics.
2. Replay long recordings under controlled conditions. Add token-level cancellation and timestamps in a structured result, then resumable chunk merging and speaker continuity. Evaluate boundary and repetition controls on legitimate repeated speech.
3. Profile sustained thermal behavior and memory. Compare CPU, Hexagon and an isolated GPU candidate with matched output controls. Consider adaptive device selection only after measuring loading and switching costs.
4. Investigate fine-tunes, vocabulary hints, incremental windows and second passes behind the same engine API. Keep stable controls for the original engines.
