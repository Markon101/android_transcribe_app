#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
rev=8b59f08c33b40d3ca01e1403093cac9c4dafc448
dir=build/moss-src
if [ ! -e "$dir/.git" ]; then
    git init -q "$dir"
    git -C "$dir" remote add origin https://github.com/Markon101/moss-transcribe.cpp.git
fi
if ! git -C "$dir" rev-parse --verify HEAD >/dev/null 2>&1; then
    git -C "$dir" fetch --depth=1 origin "$rev"
    git -C "$dir" checkout --detach "$rev"
fi
[ "$(git -C "$dir" rev-parse HEAD)" = "$rev" ] || exit 1
git -C "$dir" submodule update --init --depth 1
test -z "$(git -C "$dir" status --porcelain)" || { echo "Dirty MOSS dependency" >&2; exit 1; }
