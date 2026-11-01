#!/usr/bin/env bash
# Read-only, offline release evidence gate for an existing LOLA Android APK.
# Does NOT build, sign, install, or fetch anything.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK="${1:-$ROOT/out/lola-aigentic-debug.apk}"
REPORT="${2:-$ROOT/out/apk-release-evidence.txt}"
mkdir -p "$(dirname "$REPORT")"
pass=0; fail=0; blocked=0
: > "$REPORT"
record() {
  local status="$1" gate="$2" detail="$3"
  printf '%s | %s | %s\n' "$status" "$gate" "$detail" | tee -a "$REPORT"
  case "$status" in
    PASS) pass=$((pass+1));;
    FAIL) fail=$((fail+1));;
    BLOCKED) blocked=$((blocked+1));;
  esac
}
record "PASS" "Read-only mode" "No build, installation, network or payment actions"
if [[ ! -s "$APK" ]]; then
  record "BLOCKED" "APK file" "No nonempty APK found at $APK"
  printf 'PASS=%d FAIL=%d BLOCKED=%d\n' "$pass" "$fail" "$blocked" | tee -a "$REPORT"
  exit 2
fi
record "PASS" "APK file" "Nonempty file: $APK (not proof of APK validity)"
if command -v sha256sum >/dev/null 2>&1; then
  digest="$(sha256sum "$APK" | cut -d' ' -f1)"
  record "PASS" "Artifact SHA-256 calculated" "$digest (integrity requires a trusted comparison)"
else
  record "BLOCKED" "Artifact SHA-256 calculated" "sha256sum unavailable"
fi
# Only the canonical artifact has a known adjacent expected checksum.
if [[ "$APK" == "$ROOT/out/lola-aigentic-debug.apk" ]]; then
  expected="$ROOT/out/lola-aigentic-debug.sha256"
  if [[ ! -s "$expected" ]]; then
    record "BLOCKED" "Published checksum" "No nonempty expected checksum alongside APK"
  elif ! command -v sha256sum >/dev/null 2>&1; then
    record "BLOCKED" "Published checksum" "sha256sum unavailable; checksum not checked"
  elif (cd "$ROOT/out" && sha256sum -c "$(basename "$expected")") >/dev/null 2>&1; then
    record "PASS" "Published checksum" "Matches canonical release checksum file"
  else
    record "FAIL" "Published checksum" "Checksum mismatch or invalid checksum format"
  fi
else
  record "BLOCKED" "Published checksum" "Custom APK has no recorded trusted checksum reference"
fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
TOOLS=""
if [[ -n "$SDK" && -d "$SDK/build-tools" ]]; then
  for candidate in "$SDK/build-tools/34.0.0" "$SDK"/build-tools/*; do
    [[ -x "$candidate/apksigner" && -x "$candidate/zipalign" && -x "$candidate/aapt" ]] || continue
    version="${candidate##*/}"
    [[ "$version" =~ ^([0-9]+)\.[0-9]+\.[0-9]+$ ]] || continue
    (( ${BASH_REMATCH[1]} >= 34 )) || continue
    TOOLS="$candidate"
    break
  done
fi
if [[ -z "$TOOLS" ]]; then
  record "BLOCKED" "SDK release tools" "Requires installed build-tools >=34 with apksigner, zipalign and aapt"
  record "BLOCKED" "Signature, alignment and manifest" "Actual APK verification not executed"
else
  record "PASS" "SDK release tools" "Found installed tools at $TOOLS"
  if cert_info="$("$TOOLS/apksigner" verify --verbose --print-certs "$APK" 2>&1)"; then
    record "PASS" "APK cryptographic signature" "apksigner verification succeeded"
    cert_sha="$(printf '%s\n' "$cert_info" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
    if [[ "$cert_sha" =~ ^[[:xdigit:]]{64}$ ]]; then
      record "PASS" "Signing certificate fingerprint" "$cert_sha"
      if [[ -n "${LOLA_EXPECTED_SIGNER_SHA256:-}" ]]; then
        if [[ "${cert_sha,,}" == "${LOLA_EXPECTED_SIGNER_SHA256,,}" ]]; then
          record "PASS" "Signing certificate continuity" "Matches explicitly supplied expected fingerprint"
        else
          record "FAIL" "Signing certificate continuity" "Does not match expected fingerprint"
        fi
      else
        record "BLOCKED" "Signing certificate continuity" "Expected installed-app fingerprint not provided"
      fi
    else
      record "FAIL" "Signing certificate fingerprint" "apksigner succeeded without a parseable SHA-256 certificate fingerprint"
    fi
  else
    record "FAIL" "APK cryptographic signature" "apksigner rejected file: ${cert_info:0:160}"
  fi
  if "$TOOLS/zipalign" -c 4 "$APK" >/dev/null 2>&1; then
    record "PASS" "ZIP alignment" "zipalign -c 4 succeeded"
  else
    record "FAIL" "ZIP alignment" "zipalign rejected file"
  fi
  if manifest="$("$TOOLS/aapt" dump badging "$APK" 2>&1)"; then
    package_name="$(printf '%s\n' "$manifest" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1)"
    min_sdk="$(printf '%s\n' "$manifest" | sed -n "s/^sdkVersion:'\([^']*\)'.*/\1/p" | head -1)"
    target_sdk="$(printf '%s\n' "$manifest" | sed -n "s/^targetSdkVersion:'\([^']*\)'.*/\1/p" | head -1)"
    if [[ "$package_name" == "com.lola.aigentic" && "$min_sdk" == "24" && "$target_sdk" == "34" ]]; then
      record "PASS" "Android manifest identity" "package=$package_name minSdk=$min_sdk targetSdk=$target_sdk"
    else
      record "FAIL" "Android manifest identity" "Unexpected: package=$package_name minSdk=$min_sdk targetSdk=$target_sdk"
    fi
  else
    record "FAIL" "Android manifest identity" "aapt rejected file: ${manifest:0:160}"
  fi
fi
record "BLOCKED" "Physical-device install and launch" "Run the separate explicitly authorized on-device installation and UI smoke; this script is read-only"
printf 'PASS=%d FAIL=%d BLOCKED=%d\n' "$pass" "$fail" "$blocked" | tee -a "$REPORT"
if (( fail > 0 )); then exit 1; fi
if (( blocked > 0 )); then exit 2; fi
exit 0
