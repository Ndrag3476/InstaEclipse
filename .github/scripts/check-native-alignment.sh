#!/usr/bin/env bash
# Fails if any native library in the APK has an ELF LOAD segment aligned below 16 KB.
# Android 15+ devices with 16 KB pages refuse to map such libraries (System.load throws
# UnsatisfiedLinkError), which would leave the module without any hooks.
set -euo pipefail
apk="${1:?usage: check-native-alignment.sh <apk>}"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT

# Extract exact entry names instead of a `lib/*` shell pattern: some Info-ZIP builds do not
# expand that pattern, and the old fallback then reported "no native libs" even when the APK
# contained them (silently skipping the gate).
mapfile -t entries < <(unzip -Z1 "$apk" | grep -E '^lib/[^/]+/[^/]+\.so$' || true)
if [ "${#entries[@]}" -eq 0 ]; then
  echo "no native libs in $apk"; exit 0
fi
for entry in "${entries[@]}"; do
  mkdir -p "$tmp/$(dirname "$entry")"
  unzip -q -o "$apk" "$entry" -d "$tmp"
done

fail=0
while IFS= read -r so; do
  # 64-bit ABIs only: 32-bit devices don't use 16 KB pages.
  case "$so" in *arm64-v8a/*|*x86_64/*) ;; *) continue ;; esac
  bad=0
  for a in $(readelf -lW "$so" | awk '$1=="LOAD"{print $NF}'); do
    if (( a < 0x4000 )); then bad=1; fi
  done
  if [ "$bad" = 1 ]; then echo "::error::${so#$tmp/}: a LOAD segment is aligned below 0x4000 (16 KB)"; fail=1
  else echo "ok  ${so#$tmp/}"; fi
done < <(find "$tmp/lib" -name '*.so')

# Also check the APK container: a 16 KB-page device may load the lib straight from the APK
# (extractNativeLibs=false), which requires 16 KB zip alignment as well as ELF segments.
if [ -n "${ANDROID_HOME:-}" ]; then
  zipalign=$(ls "$ANDROID_HOME"/build-tools/*/zipalign 2>/dev/null | sort -V | tail -1)
  if [ -n "$zipalign" ]; then
    if ! "$zipalign" -c -P 16 4 "$apk"; then
      echo "::error::$apk: zip entry alignment is not 16 KB compatible"
      fail=1
    else
      echo "ok  $apk (zip alignment)"
    fi
  fi
fi
exit $fail
