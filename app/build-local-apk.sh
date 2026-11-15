#!/usr/bin/env bash
# Verify a LOLA Aigentic debug APK build without GitHub Actions.
# No paid runner or API service is used by this script.
set -Eeuo pipefail

die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
info() { printf 'LOLA BUILD: %s\n' "$*"; }

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

command -v java >/dev/null 2>&1 || die "Java missing. Install JDK 17 or newer."
java_major="$(java -version 2>&1 | awk 'NR==1 { for (i=1; i<=NF; i++) { token=$i; gsub(/"/, "", token); if (token ~ /^[0-9]+([._+-][0-9A-Za-z._+-]*)?$/) { split(token, parts, /[._+-]/); major=parts[1]; if (major=="1" && parts[2] ~ /^[0-9]+$/) major=parts[2]; print major; exit } } }')"
[[ "$java_major" =~ ^[0-9]+$ ]] || die "Unable to identify Java version."
(( java_major >= 17 )) || die "JDK 17+ required; detected Java $java_major."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$SDK" && -d "$SDK" ]] || die "Set ANDROID_HOME to an installed Android SDK directory."
if [[ -n "${ANDROID_HOME:-}" && -n "${ANDROID_SDK_ROOT:-}" && "$ANDROID_HOME" != "$ANDROID_SDK_ROOT" ]]; then
  die "ANDROID_HOME and ANDROID_SDK_ROOT disagree."
fi
[[ -f "$SDK/platforms/android-34/android.jar" ]] || die "Install Android SDK platform 34."
TOOLS="$SDK/build-tools/34.0.0"
[[ -x "$TOOLS/apksigner" ]] || die "Install Android SDK build-tools 34.0.0 (apksigner missing)."
[[ -x "$TOOLS/zipalign" ]] || die "Install Android SDK build-tools 34.0.0 (zipalign missing)."
[[ -f "gradle/wrapper/gradle-wrapper.jar" ]] || die "Gradle wrapper JAR is missing."
[[ -f "gradlew" ]] || die "Gradle wrapper script is missing."
command -v sha256sum >/dev/null 2>&1 || die "sha256sum missing; install coreutils before starting the build."
if [[ "${LOLA_DEVICE_SMOKE:-0}" == "1" ]]; then
  command -v adb >/dev/null 2>&1 || die "LOLA_DEVICE_SMOKE=1 but adb is unavailable."
fi

info "Running JVM unit tests..."
bash ./gradlew :app:testDebugUnitTest --no-daemon --stacktrace

info "Running Android lint..."
bash ./gradlew :app:lintDebug --no-daemon --stacktrace

info "Building debug APK..."
bash ./gradlew :app:assembleDebug --no-daemon --stacktrace

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[[ -s "$APK" ]] || die "Gradle returned success but APK was not generated."
info "Checking debug APK signature and zip alignment..."
"$TOOLS/apksigner" verify --verbose "$APK" || die "Debug APK signature verification failed."
"$TOOLS/zipalign" -c 4 "$APK" || die "Debug APK zip alignment failed."

OUT_DIR="$ROOT/out"
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/lola-aigentic-debug.apk"
cp "$APK" "$OUT"
[[ -s "$OUT" ]] || die "Unable to copy verified APK."
(cd "$OUT_DIR" && sha256sum "$(basename "$OUT")" > lola-aigentic-debug.sha256)
(cd "$OUT_DIR" && sha256sum -c lola-aigentic-debug.sha256) || die "APK checksum validation failed."

info "BUILD_VERIFIED: $OUT (unit tests, lint, assemble, signature, alignment, checksum)"
if [[ "${LOLA_DEVICE_SMOKE:-0}" == "1" ]]; then
  # Capture adb's exit status explicitly: process substitution can hide adb failures.
  adb_list="$(adb devices)" || die "Unable to enumerate Android devices."
  mapfile -t devices < <(printf '%s\n' "$adb_list" | awk 'NR>1 && $2=="device" {print $1}')
  (("${#devices[@]}" == 1)) || die "Device smoke test requires exactly one authorized device; found ${#devices[@]}."
  serial="${devices[0]}"
  info "Installing on Android device $serial..."
  adb -s "$serial" install -r "$OUT" || die "Device installation failed."
  info "INSTALL_VERIFIED: $serial"
  info "Launching Android application..."
  adb -s "$serial" shell am force-stop com.lola.aigentic || die "Unable to reset application."
  launch="$(adb -s "$serial" shell monkey -p com.lola.aigentic -c android.intent.category.LAUNCHER 1 2>&1)" || die "Launcher smoke test failed: $launch"
  [[ "$launch" == *"Events injected: 1"* ]] || die "Launcher did not confirm event injection: $launch"
  # A launcher event alone does not establish that the app process survived startup.
  sleep 3
  pid_output="$(adb -s "$serial" shell pidof com.lola.aigentic 2>/dev/null)" || die "Unable to confirm application process after launch (pidof failed)."
  pid="$(printf '%s' "$pid_output" | tr '\r\n' '  ' | xargs)"
  [[ "$pid" =~ ^[0-9]+([[:space:]][0-9]+)*$ ]] || die "Invalid or missing application PID after launch: $pid"
  info "PROCESS_SMOKE: PASS (PID $pid observed after startup; not a stability or functional test)"
  info "LAUNCH_SMOKE: PASS (launcher event and short-lived process observed)"
  info "RUNTIME_VERIFIED: NOT_RUN (requires behavioral tests)"
else
  info "INSTALL_VERIFIED: NOT_RUN (set LOLA_DEVICE_SMOKE=1 with one authorized device)"
  info "RUNTIME_VERIFIED: NOT_RUN (requires on-device behavioral tests)"
fi
info "Android install: adb install -r \"$OUT\""
info "This debug APK uses the default development signing key. Do not distribute it as a production release."
