#!/usr/bin/env bash
# Assert a PUBLISHED GitHub release is Obtainium-compatible.
# Usage: scripts/check-release.sh <tag> [owner/repo]     e.g. scripts/check-release.sh v1.0.0-rc1
# Needs: gh (authenticated), apkanalyzer + apksigner (Android SDK cmdline/build-tools) on PATH.
# Optional: EXPECTED_CERT_SHA256=<hex> pins the signing certificate explicitly.
# The pure rules are unit-tested in buildSrc ReleaseChecks.kt (ReleaseChecksTest), and this script itself runs against
# fake gh/apkanalyzer/apksigner in CheckReleaseScriptTest; keep all three in sync.
set -euo pipefail

TAG="${1:?usage: check-release.sh <tag> [owner/repo]}"
REPO="${2:-EzraGubbay/quire-android}"
APP_ID="com.ezragubbay.quire"
fail=0
bad() { echo "FAIL: $*" >&2; fail=1; }
ok() { echo "ok:   $*"; }

for tool in gh apkanalyzer apksigner; do
  command -v "$tool" >/dev/null || { echo "missing required tool: $tool" >&2; exit 2; }
done

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Rule 1: exactly one .apk asset. A failing `gh` inside process substitution would not trip pipefail, so the tag is
# checked first and the asset list is read from a variable.
assets="$(gh release view "$TAG" --repo "$REPO" --json assets --jq '.assets[].name')" || {
  echo "FAIL: release $TAG not found in $REPO" >&2
  exit 1
}
# <newline-separated asset names> -> number of names ending in .apk (case-insensitive).
count_apks() {
  local n=0 a
  while IFS= read -r a; do
    [ -n "$a" ] || continue
    case "$(printf '%s' "$a" | tr '[:upper:]' '[:lower:]')" in *.apk) n=$((n + 1)) ;; esac
  done <<<"$1"
  echo "$n"
}
apk_count="$(count_apks "$assets")"
if [ "$apk_count" -eq 1 ]; then ok "exactly one .apk asset"; else bad "expected exactly one .apk asset, found $apk_count"; fi
[ "$apk_count" -ge 1 ] || exit 1

# <tag> <dir> -> sets A_ID A_NAME A_CODE A_CERT. Every step returns 1 on failure by itself: the caller uses it in an
# `||` context, where `set -e` is off inside the function.
apk_info() {
  local apk certs
  mkdir -p "$2"
  gh release download "$1" --repo "$REPO" --pattern '*.apk' --dir "$2" --clobber || return 1
  apk="$(find "$2" -name '*.apk' | head -n1)"
  [ -n "$apk" ] || return 1
  A_ID="$(apkanalyzer manifest application-id "$apk")" || return 1
  A_NAME="$(apkanalyzer manifest version-name "$apk")" || return 1
  A_CODE="$(apkanalyzer manifest version-code "$apk")" || return 1
  certs="$(apksigner verify --print-certs "$apk")" || return 1
  A_CERT="$(printf '%s\n' "$certs" | sed -n 's/.*certificate SHA-256 digest: //p' | head -n1)"
  [ -n "$A_CERT" ] || return 1
}

apk_info "$TAG" "$work/current" || {
  echo "FAIL: could not read the APK of $TAG" >&2
  exit 1
}
cur_id="$A_ID" cur_name="$A_NAME" cur_code="$A_CODE" cur_cert="$A_CERT"
echo "applicationId=$cur_id versionName=$cur_name versionCode=$cur_code cert-sha256=$cur_cert"

# Rule 2: stable applicationId.
if [ "$cur_id" = "$APP_ID" ]; then ok "applicationId is $APP_ID"; else bad "applicationId '$cur_id' != $APP_ID"; fi

# Rule 3: versionName == tag without leading v.
case "$TAG" in v*) ;; *) bad "tag must start with 'v': $TAG" ;; esac
if [ "$cur_name" = "${TAG#v}" ]; then ok "versionName matches tag"; else bad "versionName '$cur_name' != '${TAG#v}'"; fi

# Rule 4: stable signing certificate (explicit pin, and equal to every earlier release).
if [ -n "${EXPECTED_CERT_SHA256:-}" ]; then
  expected="$(printf '%s' "$EXPECTED_CERT_SHA256" | tr -d ':' | tr '[:upper:]' '[:lower:]')"
  if [ "$cur_cert" = "$expected" ]; then ok "certificate matches EXPECTED_CERT_SHA256"; else bad "certificate $cur_cert != expected $expected"; fi
fi

# Rule 5: strictly increasing versionCode vs. all earlier releases.
tags="$(gh release list --repo "$REPO" --limit 100 --json tagName --jq '.[].tagName')" || {
  echo "FAIL: could not list releases" >&2
  exit 1
}
max_prev=0
while IFS= read -r prev; do
  [ -n "$prev" ] && [ "$prev" != "$TAG" ] || continue
  prev_assets="$(gh release view "$prev" --repo "$REPO" --json assets --jq '.assets[].name')" || {
    bad "could not list assets of $prev"
    continue
  }
  if [ "$(count_apks "$prev_assets")" -eq 0 ]; then
    echo "skip $prev (no apk)"
    continue
  fi
  apk_info "$prev" "$work/prev-$prev" || {
    bad "could not read the APK of $prev"
    continue
  }
  [ "$A_CERT" = "$cur_cert" ] || bad "certificate differs from $prev ($A_CERT)"
  [ "$A_ID" = "$cur_id" ] || bad "applicationId differs from $prev ($A_ID)"
  case "$A_CODE" in
    '' | *[!0-9]*)
      echo "skip $prev (bad versionCode)"
      continue
      ;;
  esac
  [ "$A_CODE" -le "$max_prev" ] || max_prev="$A_CODE"
done <<<"$tags"
if [ "$cur_code" -gt "$max_prev" ]; then ok "versionCode $cur_code > previous max $max_prev"; else bad "versionCode $cur_code not > previous max $max_prev"; fi

[ "$fail" -eq 0 ] && echo "PASS: $TAG is Obtainium-compatible"
exit "$fail"
