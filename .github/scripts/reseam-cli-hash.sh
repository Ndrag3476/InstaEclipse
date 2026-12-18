#!/usr/bin/env bash
# Prints the SHA-256 we recorded for a reseam CLI version, or fails when there is none.
# reseam's server publishes no checksums, so reseam/cli.sha256 holds our own: "<version> <sha256>".
set -euo pipefail
file="$(dirname "$0")/../../reseam/cli.sha256"
[ -f "$file" ] || exit 1
hash=$(awk -v v="$1" '$1 == v { print $2; exit }' "$file" | tr -d '\r')
[[ "$hash" =~ ^[0-9a-f]{64}$ ]] || exit 1
echo "$hash"
