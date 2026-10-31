#!/usr/bin/env bash
# Build a verified, installable LOLA Aigentic debug APK without GitHub Actions.
# No paid runner or API service is used by this script.
set -Eeuo pipefail

die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
info() { printf 'LOLA BUILD: %s\n' "$*"; }

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

# A failed rebuild must not leave an older APK at the canonical output path.
# Preserve prior artifacts under archive, never describe them as this build.
OUT_DIR="$ROOT/out"
OUT="$OUT_DIR/lola-aigentic-debug.apk"
CHECKSUM="$OUT_DIR/lola-aigentic-debug.sha256"
mkdir -p "$OUT_DIR"
if [[ -e "$OUT" || -L "$OUT" || -e "$CHECKSUM" || -L "$CHECKSUM" ]]; then
  archive="$OUT_DIR/archive/$(date -u '+%Y%m%dT%H%M%SZ')-$"
  mkdir -p "$archive"
  for previous in "$OUT" "$CHECKSUM"; do
    if [[ -e "$previous" || -L "$previous" ]]; then mv -- "$previous" "$archive/"; fi
  done
  info "Archived prior artifacts to $archive (not current build outputs)."
fi

command -v java >/dev/null 2>&1 || die "Java missing. Install JDK 17 or newer."
java_major="$(java -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*/\1/p')"
[[ "$java_major" =~ ^[0-9]+$ ]] || die "Unable to identify Java version."
(( java_major >= 17 )) || die "JDK 17+ required; detected Java $java_major."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$SDK" && -d "$SDK" ]] || die "Set ANDROID_HOME to an installed Android SDK directory."
if [[ -n "${ANDROID_HOME:-}" && -n "${ANDROID_SDK_ROOT:-}" && "$ANDROID_HOME" != "$ANDROID_SDK_ROOT" ]]; then
  die "ANDROID_HOME and ANDROID_SDK_ROOT disagree."
fi
[[ -f "$SDK/platforms/android-34/android.jar" ]] || die "Install Android SDK platform 34."
# Prefer the project's API-34 tools, but accept compatible newer installed
# SDK tool pairs. Mobile IDEs may install only a newer build-tools package.
TOOLS=""
for candidate in "$SDK/build-tools/34.0.0" "$SDK"/build-tools/*; do
  [[ -x "$candidate/apksigner" && -x "$candidate/zipalign" ]] || continue
  version="${candidate##*/}"
  [[ "$version" =~ ^([0-9]+)\.[0-9]+\.[0-9]+$ ]] || continue
  (( ${BASH_REMATCH[1]} >= 34 )) || continue
  TOOLS="$candidate"
  break
done
[[ -n "$TOOLS" ]] || die "Install Android SDK build-tools 34.0.0 or newer with apksigner and zipalign."
info "APK verification tools: $TOOLS"
[[ -f "gradle/wrapper/gradle-wrapper.jar" ]] || die "Gradle wrapper JAR is missing."
[[ -f "gradlew" ]] || die "Gradle wrapper script is missing."

chmod +x "./gradlew"
info "Running JVM unit tests..."
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace

info "Running Android lint gate..."
./gradlew :app:lintDebug --no-daemon --stacktrace

info "Building debug APK..."
./gradlew :app:assembleDebug --no-daemon --stacktrace

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[[ -s "$APK" ]] || die "Gradle returned success but APK was not generated."
info "Checking debug APK signature and zip alignment..."
"$TOOLS/apksigner" verify --verbose "$APK" || die "Debug APK signature verification failed."
"$TOOLS/zipalign" -c 4 "$APK" || die "Debug APK zip alignment failed."

command -v sha256sum >/dev/null 2>&1 || die "sha256sum required for the checksum verification gate."
STAGE_APK="$(mktemp "$OUT_DIR/.lola-aigentic-debug.apk.XXXXXX")"
STAGE_SUM="$(mktemp "$OUT_DIR/.lola-aigentic-debug.sha256.XXXXXX")"
published=0
cleanup_staging() {
  rm -f -- "$STAGE_APK" "$STAGE_SUM"
  if (( published == 0 )); then rm -f -- "$OUT" "$CHECKSUM"; fi
}
trap cleanup_staging EXIT
cp "$APK" "$STAGE_APK"
[[ -s "$STAGE_APK" ]] || die "Unable to stage verified APK."
digest="$(sha256sum "$STAGE_APK")"
digest="${digest%% *}"
[[ "$digest" =~ ^[[:xdigit:]]{64}$ ]] || die "Invalid SHA-256 result."
printf '%s  %s\n' "$digest" "$(basename "$OUT")" > "$STAGE_SUM"
mv -- "$STAGE_APK" "$OUT"
mv -- "$STAGE_SUM" "$CHECKSUM"
(cd "$OUT_DIR" && sha256sum -c "$(basename "$CHECKSUM")") || die "APK checksum verification failed."
published=1

info "BUILD/SIGNATURE/ALIGNMENT VERIFIED APK: $OUT"
if [[ "${LOLA_VERIFY_INSTALL:-0}" == "1" ]]; then
  command -v adb >/dev/null 2>&1 || die "LOLA_VERIFY_INSTALL=1 requires adb."
  adb get-state | grep -qx device || die "No authorized Android device connected."
  adb install -r "$OUT" || die "APK installation failed."
  adb shell pm path com.lola.aigentic | grep -q '^package:' ||
    die "Device package manager cannot locate installed LOLA."
  info "DEVICE INSTALL VERIFIED"
  # Basic activity launch smoke; rendering and interaction still require UI tests.
  adb shell am start -W -n com.lola.aigentic/.MainActivity ||
    die "Installed APK cannot launch MainActivity."
  info "DEVICE ACTIVITY LAUNCH VERIFIED (UI functionality not yet verified)"
else
  info "DEVICE INSTALL NOT VERIFIED: set LOLA_VERIFY_INSTALL=1 with an authorized adb device."
fi
info "This debug APK uses the default development signing key. Do not distribute it as a production release."
