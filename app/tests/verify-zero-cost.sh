#!/usr/bin/env bash
# Local, no-paid-Runner verification. It never invokes GitHub Actions or an API.
# Usage from the app/ Gradle project:
#   bash tests/verify-zero-cost.sh [report-path]
set -uo pipefail
cd "$(dirname "$0")/.."
report="${1:-release-verification.md}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
pass=0; fail=0; blocked=0
printf '# LOLA local verification — %s\n\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" > "$report"
printf 'Commit: `%s`\n\n' "$(git rev-parse HEAD 2>/dev/null || echo unavailable)" >> "$report"
gate() {
  local name="$1" result="$2" detail="$3"
  printf '| %s | %s | %s |\n' "$name" "$result" "$detail" >> "$report"
  printf '%s: %s — %s\n' "$result" "$name" "$detail"
  case "$result" in PASS) pass=$((pass+1));; FAIL) fail=$((fail+1));; BLOCKED) blocked=$((blocked+1));; esac
}
printf '| Gate | Result | Evidence |\n|---|---|---|\n' >> "$report"
if command -v kotlinc >/dev/null 2>&1 && command -v java >/dev/null 2>&1; then
  if kotlinc app/src/main/java/com/lola/aigentic/ChatHistoryPrivacy.kt \
       tests/ChatHistoryPrivacySmoke.kt -include-runtime -d "$work/history.jar" > "$work/kotlinc.log" 2>&1 &&
     java -jar "$work/history.jar" > "$work/privacy.log" 2>&1 &&
     [ "$(grep -c '^PASS ' "$work/privacy.log")" -eq 28 ]; then
    gate "Cloud-history JVM policy" PASS "28 of 28 assertions; real Kotlin bytecode"
  else
    gate "Cloud-history JVM policy" FAIL "Kotlin compile/runtime failure; see console"
    cat "$work/kotlinc.log" "$work/privacy.log" 2>/dev/null || true
  fi
else gate "Cloud-history JVM policy" BLOCKED "Requires kotlinc and java"; fi
if command -v node >/dev/null 2>&1; then
  if node --test tests/build-local-apk.test.js > "$work/node.log" 2>&1 &&
     grep -Eq '^# pass 9 "$work/node.log" &&
     grep -Eq '^# fail 0$' "$work/node.log"; then
    gate "Mock Android build script" PASS "9 of 9 controlled tests"
  else gate "Mock Android build script" FAIL "Node tests failed"; cat "$work/node.log"; fi
  if node --test tests/build-concurrency.test.js > "$work/concurrency.log" 2>&1 &&
     grep -Eq '^# pass 4$' "$work/concurrency.log" &&
     grep -Eq '^# fail 0$' "$work/concurrency.log"; then
    gate "Concurrent build lock regression" PASS "4 of 4 controlled tests"
  else
    gate "Concurrent build lock regression" FAIL "Concurrency regression failed"
    cat "$work/concurrency.log" 2>/dev/null || true
  fi
  if node --test tests/privacy-consent-ui.test.js > "$work/consent.log" 2>&1 &&
     grep -Eq '^# pass 9$' "$work/consent.log" &&
     grep -Eq '^# fail 0$' "$work/consent.log"; then
    gate "Native-consent source regression" PASS "9 of 9 static checks (device UI unverified)"
  else
    gate "Native-consent source regression" FAIL "Consent source tests failed"
    cat "$work/consent.log" 2>/dev/null || true
  fi
  if [ -f tests/research-hub-ui.test.js ]; then
    if node tests/research-hub-ui.test.js > "$work/ui.log" 2>&1 &&
       grep -qx 'TOTAL 7/7 PASS' "$work/ui.log"; then
      gate "Research UI mock" PASS "7 of 7 simulated DOM checks"
    else
      gate "Research UI mock" FAIL "Research HTML/DOM smoke failed"
      cat "$work/ui.log" 2>/dev/null || true
    fi
  else
    gate "Research UI mock" BLOCKED "Research Hub absent from this branch"
  fi
else
  gate "Node smoke tests" BLOCKED "Requires Node.js"
fi

if bash -n build-local-apk.sh; then
  gate "Build-script Bash syntax" PASS "bash -n"
else
  gate "Build-script Bash syntax" FAIL "Bash syntax error"
fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$SDK" ] && [ -f "$SDK/platforms/android-34/android.jar" ]; then
  gate "Android SDK 34" PASS "platform 34 android.jar exists; tools still require verification"
else
  gate "Android SDK 34" BLOCKED "ANDROID_HOME or ANDROID_SDK_ROOT lacks platform 34"
fi

if [ "${LOLA_RUN_ANDROID:-0}" = "1" ]; then
  if [ -z "$SDK" ] || [ ! -f "$SDK/platforms/android-34/android.jar" ]; then
    gate "Full Android APK verification" BLOCKED "SDK 34 unavailable"
  elif bash build-local-apk.sh > "$work/android-build.log" 2>&1; then
    gate "Full Android APK verification" PASS "Gradle tests, lint, build, signature, alignment and checksum"
  else
    gate "Full Android APK verification" FAIL "Build failed, see local Android build log"
    tail -100 "$work/android-build.log" 2>/dev/null || true
  fi
else
  gate "Full Android APK verification" BLOCKED "Not run; set LOLA_RUN_ANDROID=1 to opt in"
fi

printf '\nGit source SHA-256:\n\n```\n' >> "$report"
for source in app/src/main/java/com/lola/aigentic/ChatHistoryPrivacy.kt tests/ChatHistoryPrivacySmoke.kt build-local-apk.sh; do
  [ ! -f "$source" ] || sha256sum "$source" >> "$report"
done
printf '```\n\n' >> "$report"
printf '**Important:** mocked/standalone checks are NOT proof of Android Gradle, APK signing, installation, or real cloud-provider behavior. No paid Actions or model requests are invoked by this script.\n\n' >> "$report"
printf 'PASS=%s FAIL=%s BLOCKED=%s\n' "$pass" "$fail" "$blocked" | tee -a "$report"
if [ "$fail" -gt 0 ]; then exit 1; fi
if [ "$blocked" -gt 0 ]; then exit 2; fi
exit 0
 "$work/node.log" &&
     grep -Eq '^# fail 0$' "$work/node.log"; then
    gate "Mock Android build script" PASS "7 of 7 controlled tests"
  else gate "Mock Android build script" FAIL "Node tests failed"; cat "$work/node.log"; fi
  if node --test tests/build-concurrency.test.js > "$work/concurrency.log" 2>&1 &&
     grep -Eq '^# pass 4$' "$work/concurrency.log" &&
     grep -Eq '^# fail 0$' "$work/concurrency.log"; then
    gate "Concurrent build lock regression" PASS "4 of 4 controlled tests"
  else
    gate "Concurrent build lock regression" FAIL "Concurrency regression failed"
    cat "$work/concurrency.log" 2>/dev/null || true
  fi
  if node --test tests/privacy-consent-ui.test.js > "$work/consent.log" 2>&1 &&
     grep -Eq '^# pass 9$' "$work/consent.log" &&
     grep -Eq '^# fail 0$' "$work/consent.log"; then
    gate "Native-consent source regression" PASS "9 of 9 static checks (device UI unverified)"
  else
    gate "Native-consent source regression" FAIL "Consent source tests failed"
    cat "$work/consent.log" 2>/dev/null || true
  fi
  if [ -f tests/research-hub-ui.test.js ]; then
    if node tests/research-hub-ui.test.js > "$work/ui.log" 2>&1 &&
       grep -qx 'TOTAL 7/7 PASS' "$work/ui.log"; then
      gate "Research UI mock" PASS "7 of 7 simulated DOM checks"
    else
      gate "Research UI mock" FAIL "Research HTML/DOM smoke failed"
      cat "$work/ui.log" 2>/dev/null || true
    fi
  else
    gate "Research UI mock" BLOCKED "Research Hub absent from this branch"
  fi
else
  gate "Node smoke tests" BLOCKED "Requires Node.js"
fi

if bash -n build-local-apk.sh; then
  gate "Build-script Bash syntax" PASS "bash -n"
else
  gate "Build-script Bash syntax" FAIL "Bash syntax error"
fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$SDK" ] && [ -f "$SDK/platforms/android-34/android.jar" ]; then
  gate "Android SDK 34" PASS "platform 34 android.jar exists; tools still require verification"
else
  gate "Android SDK 34" BLOCKED "ANDROID_HOME or ANDROID_SDK_ROOT lacks platform 34"
fi

if [ "${LOLA_RUN_ANDROID:-0}" = "1" ]; then
  if [ -z "$SDK" ] || [ ! -f "$SDK/platforms/android-34/android.jar" ]; then
    gate "Full Android APK verification" BLOCKED "SDK 34 unavailable"
  elif bash build-local-apk.sh > "$work/android-build.log" 2>&1; then
    gate "Full Android APK verification" PASS "Gradle tests, lint, build, signature, alignment and checksum"
  else
    gate "Full Android APK verification" FAIL "Build failed, see local Android build log"
    tail -100 "$work/android-build.log" 2>/dev/null || true
  fi
else
  gate "Full Android APK verification" BLOCKED "Not run; set LOLA_RUN_ANDROID=1 to opt in"
fi

printf '\nGit source SHA-256:\n\n```\n' >> "$report"
for source in app/src/main/java/com/lola/aigentic/ChatHistoryPrivacy.kt tests/ChatHistoryPrivacySmoke.kt build-local-apk.sh; do
  [ ! -f "$source" ] || sha256sum "$source" >> "$report"
done
printf '```\n\n' >> "$report"
printf '**Important:** mocked/standalone checks are NOT proof of Android Gradle, APK signing, installation, or real cloud-provider behavior. No paid Actions or model requests are invoked by this script.\n\n' >> "$report"
printf 'PASS=%s FAIL=%s BLOCKED=%s\n' "$pass" "$fail" "$blocked" | tee -a "$report"
if [ "$fail" -gt 0 ]; then exit 1; fi
if [ "$blocked" -gt 0 ]; then exit 2; fi
exit 0
