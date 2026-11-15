# LOLA P0 failure recheck — 2026-10-25

## Evidence (GitHub Actions, commit 53213ea3cac04581683e5162409dd1de82aa042f)

| Run | Workflow | Job | Result | Step evidence |
|---|---|---|---|---|
| 40157763338 | Android APK build #93 | groq-token-check | failure | steps: null |
| 40157763338 | Android APK build #93 | hf-token-check | failure | steps: null |
| 40157763338 | Android APK build #93 | build | failure | steps: null |
| 40157763348 | LOLA Aigentic Provider Edit APK #19 | verify-and-package | failure | steps: null |

The above results **do not demonstrate a Kotlin, lint, Gradle, or APK failure**: no step execution was returned. Root cause remains unknown. Issue #231 must remain open.

## Repair work in PR #236

- Added Android lint before assembleDebug.
- Required checksum generation and verification.
- Split build/install/runtime verification claims.
- Added optional authorized-device install/launcher check.
- Added a short process-liveness check after launch.

These are **committed source changes**, not executed test results.

## Unverified gates

1. GitHub Actions runner successfully executes at least one step.
2. Gradle `:app:testDebugUnitTest` passes.
3. Gradle `:app:lintDebug` passes.
4. Gradle `:app:assembleDebug` passes.
5. `apksigner`, `zipalign`, SHA-256 pass.
6. Authorized Android device install, launch, process survival pass.
7. Offline GGUF, OCR, provider privacy, cancellation and agent regression tests pass.

## Next owner action

Inspect the GitHub Actions error banner and account Actions budget/policy without enabling paid usage. If hosted runners cannot execute, run `cd app && bash build-local-apk.sh` with JDK17+, SDK34 and build-tools34 on a local build host. Optionally set `LOLA_DEVICE_SMOKE=1` with one authorized ADB device. Keep PR #236 draft and do not merge until real logs and device evidence exist.
