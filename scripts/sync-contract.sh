#!/usr/bin/env bash
# Re-vendor the mobile v1 contract fixtures from the quire server repo, byte for byte.
# Usage: scripts/sync-contract.sh <quire-ref>      (a branch, tag or commit, e.g. main)
# Needs: curl, jq. No token needed (the repo is public).
# Files are fetched by the resolved commit SHA (immutable, cache-safe) and verified against INDEX.json.
# Replaces <dest>/mobile-v1 exactly and writes CONTRACT_SHA and CONTRACT_SOURCE. Never commits.
# Test overrides (used by scripts/sync-contract-test.sh only): SYNC_CONTRACT_BASE_URL, SYNC_CONTRACT_DEST.
set -euo pipefail

REF="${1:?usage: sync-contract.sh <quire-ref>}"
REPO="EzraGubbay/quire"
SRC="docs/api/fixtures/mobile-v1"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="${SYNC_CONTRACT_DEST:-$ROOT/app/src/test/resources/contract}"

die() { echo "sync-contract: $*" >&2; exit 1; }
for tool in curl jq; do
  command -v "$tool" >/dev/null || { echo "missing required tool: $tool" >&2; exit 2; }
done

sha256() {
  if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}
fetch() { curl -fsSL --retry 3 --retry-all-errors --connect-timeout 10 --max-time 60 -o "$2" "$1"; }

if [[ "$REF" =~ ^[0-9a-f]{40}$ ]]; then
  COMMIT="$REF"
else
  COMMIT="$(curl -fsSL --retry 3 -H 'Accept: application/vnd.github.sha' "https://api.github.com/repos/$REPO/commits/$REF")"
fi
[[ "$COMMIT" =~ ^[0-9a-f]{40}$ ]] || die "could not resolve '$REF' to a 40-hex commit"

BASE="${SYNC_CONTRACT_BASE_URL:-https://raw.githubusercontent.com/$REPO/$COMMIT/$SRC}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/out"

fetch "$BASE/INDEX.json" "$work/out/INDEX.json"
jq -e '(.contractVersion|type=="string") and (.files|type=="object") and (.files|length>0)' \
  "$work/out/INDEX.json" >/dev/null || die "INDEX.json has an unexpected shape"

while read -r name want; do
  [[ "$name" =~ ^[A-Za-z0-9._-]+$ && "$name" != INDEX.json && "$name" != .* ]] || die "unsafe file name in INDEX: $name"
  [[ "$want" =~ ^[0-9a-f]{64}$ ]] || die "bad hash for $name in INDEX"
  fetch "$BASE/$name" "$work/out/$name"
  got="$(sha256 "$work/out/$name")"
  [ "$got" = "$want" ] || die "hash mismatch for $name: INDEX says $want, downloaded $got"
done < <(jq -r '.files|to_entries[]|"\(.key) \(.value)"' "$work/out/INDEX.json")

# Summary against what is vendored now.
old_version="none"
: > "$work/old.txt"
if [ -d "$DEST/mobile-v1" ]; then
  [ -f "$DEST/mobile-v1/INDEX.json" ] && old_version="$(jq -r .contractVersion "$DEST/mobile-v1/INDEX.json")"
  for f in "$DEST/mobile-v1"/*; do
    [ -f "$f" ] && echo "$(basename "$f") $(sha256 "$f")" >> "$work/old.txt"
  done
fi
: > "$work/new.txt"
for f in "$work/out"/*; do echo "$(basename "$f") $(sha256 "$f")" >> "$work/new.txt"; done
echo "contractVersion $old_version -> $(jq -r .contractVersion "$work/out/INDEX.json")"
awk 'FILENAME==ARGV[1]{o[$1]=$2;next} !($1 in o){print "added:   "$1} ($1 in o)&&o[$1]!=$2{print "changed: "$1}' "$work/old.txt" "$work/new.txt"
awk 'FILENAME==ARGV[1]{n[$1]=1;next} !($1 in n){print "removed: "$1}' "$work/new.txt" "$work/old.txt"

mkdir -p "$DEST"
rm -rf "$DEST/.mobile-v1.new"
cp -R "$work/out" "$DEST/.mobile-v1.new"
rm -rf "$DEST/mobile-v1"
mv "$DEST/.mobile-v1.new" "$DEST/mobile-v1"
printf '%s\n' "$(sha256 "$DEST/mobile-v1/INDEX.json")" > "$DEST/CONTRACT_SHA"
printf '%s@%s\n' "$REPO" "$COMMIT" > "$DEST/CONTRACT_SOURCE"
echo "CONTRACT_SHA $(cat "$DEST/CONTRACT_SHA")"
echo "CONTRACT_SOURCE $(cat "$DEST/CONTRACT_SOURCE")"
