#!/usr/bin/env bash
set -euo pipefail

active="${1:?Specify the active APK path from latest.json}"
version_apk='^apk/jinchi-v[0-9]+[.][0-9]+[.][0-9]+[.]apk$'
if ! [[ "$active" =~ $version_apk && -f "$active" && ! -L "$active" ]]; then
    echo "The current version APK must exist before APK retention runs." >&2
    exit 1
fi

shopt -s nullglob
other_versions=()
for apk in apk/jinchi-v*.apk; do
    if [[ "$apk" =~ $version_apk && "$apk" != "$active" && -f "$apk" && ! -L "$apk" ]]; then
        other_versions+=("$apk")
    fi
done
if (( ${#other_versions[@]} <= 4 )); then
    exit 0
fi

# The basename check above excludes spaces, newlines, and arbitrary APKs from this list.
sorted="$(ls -1t -- "${other_versions[@]}")"
mapfile -t newest_first <<< "$sorted"
rm -- "${newest_first[@]:4}"
