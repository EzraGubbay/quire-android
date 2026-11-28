#!/usr/bin/env bash
# Offline self-test for scripts/sync-contract.sh (uses file:// as the source). Run by CI (contract-drift).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
COMMIT=0123456789abcdef0123456789abcdef01234567

src="$tmp/src"; dest="$tmp/dest"
mkdir -p "$src" "$dest/mobile-v1"
printf '{"a":1}\n' > "$src/a.json"
printf '{"t":"x"}\n{"t":"y"}\n' > "$src/b.ndjson"
jq -n --arg a "$(sha "$src/a.json")" --arg b "$(sha "$src/b.ndjson")" \
  '{contractVersion:"1.0.0",files:{"a.json":$a,"b.ndjson":$b},generatedFrom:"test"}' > "$src/INDEX.json"
echo stale > "$dest/mobile-v1/old.json"
echo different > "$dest/mobile-v1/a.json"

run() { SYNC_CONTRACT_BASE_URL="file://$src" SYNC_CONTRACT_DEST="$dest" bash "$HERE/sync-contract.sh" "$COMMIT"; }

# Happy path.
run > "$tmp/run.log" || fail "happy path exited non-zero"
[ "$(ls -A "$dest/mobile-v1" | sort | tr '\n' ' ')" = "INDEX.json a.json b.ndjson " ] || fail "file set is wrong"
for f in INDEX.json a.json b.ndjson; do cmp "$src/$f" "$dest/mobile-v1/$f" || fail "$f is not byte-equal"; done
[ "$(cat "$dest/CONTRACT_SHA")" = "$(sha "$src/INDEX.json")" ] || fail "CONTRACT_SHA is wrong"
[ "$(cat "$dest/CONTRACT_SOURCE")" = "EzraGubbay/quire@$COMMIT" ] || fail "CONTRACT_SOURCE is wrong"

# Tamper: a changed byte must fail and leave the destination untouched.
cp -R "$dest" "$tmp/snapshot"
printf 'x' >> "$src/a.json"
if run > /dev/null 2>&1; then fail "tampered file was accepted"; fi
diff -r "$tmp/snapshot" "$dest" > /dev/null || fail "destination changed after a failed sync"

# Unsafe name: path traversal in INDEX must fail.
jq -n --arg h "$(sha "$src/a.json")" '{contractVersion:"1.0.0",files:{"../x.json":$h},generatedFrom:"test"}' > "$src/INDEX.json"
if run > /dev/null 2>&1; then fail "unsafe file name was accepted"; fi
diff -r "$tmp/snapshot" "$dest" > /dev/null || fail "destination changed after an unsafe-name failure"

echo "sync-contract self-test: OK"
