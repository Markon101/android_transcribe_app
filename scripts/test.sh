#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
for f in scripts/*.sh; do sh -n "$f"; done
cargo test --release --locked -j "$JOBS"
scripts/verify-apk.sh "${APK:-$apk}"
git diff --check
