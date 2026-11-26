#!/usr/bin/env bash
set -euo pipefail
BASE=a829b0e7d924139bde0278e5507f32fbf0171c03
PIN=d81235049384534c167caea52b85a694f6103d14
fail(){ printf 'BLOCKED: %s\n' "$*" >&2; exit 2; }
[[ "$(uname -s)-$(uname -m)" == Linux-x86_64 ]] || fail "Use a supported Linux x86_64 host"
ROOT=$(git rev-parse --show-toplevel) || fail "Run from the LOLA checkout"
cd "$ROOT"
git cat-file -e "$BASE^{commit}" || fail "Reviewed commit not present"
git diff --quiet "$BASE" HEAD -- android ":!android/tools/build-free-linux.sh" || fail "Android source differs from reviewed baseline"
[[ -z $(git status --porcelain --untracked-files=no) ]] || fail "Tracked working tree is dirty"
for tool in curl unzip git python3 cmake sha256sum java; do command -v "$tool" >/dev/null || fail "Missing $tool"; done
java -version 2>&1 | grep -Eq 'version "17([.]|")' || fail "Select Java 17 first"
if [[ "$#" != 1 || "$1" != "--confirm-rm0" ]]; then
  fail "Confirm included Codespaces/LFS quota and disabled paid overage, then run with --confirm-rm0"
fi
# This flag records user confirmation, not a billing API check.
# No GitHub Actions, no deployment, no Telegram calls.
WORK="$HOME/.lola-free-build"
mkdir -p "$WORK"
LOCK="$WORK/build.lock"
mkdir "$LOCK" || fail "Another build is active or a stale lock needs manual review"
trap 'rmdir "$LOCK" 2>/dev/null || true' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
export ANDROID_HOME="$WORK/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME="$WORK/gradle-cache"
mkdir -p "$ANDROID_HOME" "$WORK/downloads"
download(){
  local url="$1" file="$2" sha="$3"
  if ! printf '%s  %s\n' "$sha" "$file" | sha256sum --check --status 2>/dev/null; then
    curl --fail --location --proto '=https' --proto-redir '=https' --retry 2 --output "$file.part" "$url"
    printf '%s  %s\n' "$sha" "$file.part" | sha256sum --check
    mv "$file.part" "$file"
  fi
}
SDK_ZIP="$WORK/downloads/commandlinetools-linux-15859902_latest.zip"
GRADLE_ZIP="$WORK/downloads/gradle-8.9-bin.zip"
download https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip "$SDK_ZIP" 4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583
download https://services.gradle.org/distributions/gradle-8.9-bin.zip "$GRADLE_ZIP" d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab
if [[ ! -x "$ANDROID_HOME/cmdline-tools/15859902/bin/sdkmanager" ]]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  staging=$(mktemp -d "$WORK/sdk-stage.XXXXXX")
  unzip -q "$SDK_ZIP" -d "$staging"
  [[ ! -e "$ANDROID_HOME/cmdline-tools/15859902" ]] || fail "Partial SDK install; inspect before retry"
  mv "$staging/cmdline-tools" "$ANDROID_HOME/cmdline-tools/15859902"
  rmdir "$staging"
fi
if [[ ! -x "$WORK/gradle-8.9/bin/gradle" ]]; then
  [[ ! -e "$WORK/gradle-8.9" ]] || fail "Partial Gradle install; inspect before retry"
  unzip -q "$GRADLE_ZIP" -d "$WORK"
fi
SDKMANAGER="$ANDROID_HOME/cmdline-tools/15859902/bin/sdkmanager"
GRADLE="$WORK/gradle-8.9/bin/gradle"
# SDK license prompts require the user's own acceptance.
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" "platforms;android-35" "build-tools;35.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
NATIVE="$ROOT/android/third_party/llama.cpp"
if [[ ! -e "$NATIVE" ]]; then
  mkdir -p "$(dirname "$NATIVE")"
  git clone --filter=blob:none --no-checkout https://github.com/ggml-org/llama.cpp.git "$NATIVE"
  git -C "$NATIVE" checkout --detach "$PIN"
fi
[[ -d "$NATIVE/.git" && $(git -C "$NATIVE" rev-parse HEAD) == "$PIN" && -z $(git -C "$NATIVE" status --porcelain) ]] || fail "Expected clean pinned llama.cpp"
cd "$ROOT/android"
python3 tools/check_native_config.py app/src/main/cpp/CMakeLists.txt
# Clean prevents an earlier APK from passing as a fresh one.
"$GRADLE" --no-daemon -PlolaArm64Only=true :app:clean :app:testDebugUnitTest --stacktrace
"$GRADLE" --no-daemon -PlolaArm64Only=true :app:assembleDebug --stacktrace
APK=app/build/outputs/apk/debug/app-debug.apk
[[ -s "$APK" ]] || fail "No new APK"
TOOLS="$ANDROID_HOME/build-tools/35.0.0"
"$TOOLS/apksigner" verify --verbose --print-certs "$APK"
"$TOOLS/zipalign" -c -P 16 -v 4 "$APK"
badging=$("$TOOLS/aapt" dump badging "$APK")
grep -q "package: name='com.msa.lola'" <<< "$badging"
entries=$(unzip -Z1 "$APK")
grep -q '^lib/arm64-v8a/liblola_llama.so$' <<< "$entries"
if grep -Eq '^lib/(x86|x86_64|armeabi-v7a)/' <<< "$entries"; then fail "Unexpected APK ABI"; fi
OUT=$(mktemp -d "$ROOT/lola-verified.XXXXXX")
cp "$APK" "$OUT/lola-arm64-debug.apk"
git rev-parse HEAD > "$OUT/commit.txt"
"$TOOLS/apksigner" verify --verbose --print-certs "$APK" > "$OUT/signature.txt"
printf '%s\n' "$badging" > "$OUT/badging.txt"
(cd "$OUT"; sha256sum lola-arm64-debug.apk > SHA256SUMS; sha256sum --check SHA256SUMS)
printf 'Verified build output: %s\n' "$OUT"
printf 'Physical install, model inference and Telegram recovery still require separate tests.\n'
