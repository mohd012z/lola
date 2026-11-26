# RM0 alternative Android build (Codespaces or local Linux)

Use the isolated recovery branch. No GitHub Actions job, remote artifact upload, deployment, Telegram request, paid service or main merge is needed. GitHub Codespaces is a quota-limited option: confirm included compute/storage and any applicable LFS usage plus disabled paid overage before creating a codespace. This script cannot query billing. If quota is exhausted, stop; use an existing local Linux x86_64 computer instead. Do not make the private repo public. The official Android NDK host package is Linux x86_64, not a supported native Android/ARM64 build host.

Open the branch in a browser Codespace (2 cores if available). In its terminal select Java 17, verify java -version, then from the repository checkout:
    bash android/tools/build-free-linux.sh --confirm-rm0

Review and accept Android SDK licenses yourself when prompted. No automatic LFS pull is performed by the script; Codespaces checkout itself may have LFS implications. The script validates SHA-256 for official SDK command-line and Gradle archives, installs API 35, NDK 27.0.12077973, CMake 3.22.1, checks the pinned llama.cpp commit, executes native configuration and Android Gradle unit tests, builds arm64-v8a only, verifies package name/signature/zipalign/ABI and publishes a fresh unique output folder in the checkout. Download the APK and evidence from that folder, then delete the Codespace after saving necessary output (stopping alone retains storage). Do not commit the APK or the SDK cache.

Source references: https://developer.android.com/studio/ ; https://developer.android.com/build/releases/agp-8-7-0-release-notes ; https://gradle.org/release-checksums/ ; https://docs.github.com/en/billing/concepts/product-billing/github-codespaces .

Status: script prepared for review; no remote build environment started. Actual Gradle, signature and physical installation remain unverified.
