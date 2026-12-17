#!/bin/sh
# Android shell access varies. This verifies the installed file, not app launch.
set -eu
cd "$(dirname "$0")/.."
. scripts/env.sh
apk=${1:-$apk}
scripts/verify-apk.sh "$apk"
id=io.github.markon101.transcribe
installed=$(/system/bin/pm path "$id" | sed -n 's/^package:\(.*\/base.apk\)$/\1/p')
test -n "$installed" && cmp "$apk" "$installed" || {
    echo "Could not establish a byte-for-byte install match" >&2
    exit 1
}
echo "$id installed and matches $apk"
/system/bin/cmd package resolve-activity --brief --user "$(id -u | awk '{ print int($1/100000) }')" \
    -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "$id"
