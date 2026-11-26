# P0 native build recovery

Root cause confirmed in the native configuration: CI provisions android/third_party/llama.cpp, while the old CMake path ascended five parents from android/app/src/main/cpp to the repository root. The stub branch was silently selected when that path was absent. The repaired four-parent path matches CI. Both existing CI build and ARM64-only build now require llama.cpp, reject missing target and mark optional stub builds explicitly.

Local host CMake regression: run from repository root:
```sh
python3 android/tools/check_native_config.py android/app/src/main/cpp/CMakeLists.txt
```
Six cases exercise the actual CMake configuration with a synthetic target; not a native Android compile, real inference test, or APK.

GitHub hosted runner pre-step failure remains separate and unresolved. No billing or runner configuration changed. Keep repository private and main unchanged. Verify remaining included compute and artifact quota and disable paid overage before manually running any hosted job. Manual workflow_dispatch is branch-dependent; if unavailable, use a local supported desktop Linux/Android SDK host rather than merge an unverified workflow.

Local build requires clean checked-out feature branch, Java 17, Gradle 8.9, Android SDK 35, compatible installed NDK and CMake 3.22.1, pinned llama.cpp at android/third_party/llama.cpp (d81235049384534c167caea52b85a694f6103d14) and materialized LFS fixtures. From android/ run:
```sh
gradle --offline -PlolaArm64Only=true :app:testDebugUnitTest --stacktrace
gradle --offline -PlolaArm64Only=true :app:assembleDebug --stacktrace
```
Offline build requires already cached dependencies. Never pretend an APK was produced if these commands cannot run. Verify package com.msa.lola, signature, ARM64 native library, checksum and separate physical installation/inference before release.
