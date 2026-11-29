# LOLA Aigentic: no-paid Android build lock and artifact recovery

This is the operator procedure for draft [PR #243](https://github.com/mohd012z/lola/pull/243), layered on [PR #239](https://github.com/mohd012z/lola/pull/239). It is **not** evidence of an installable APK. The script never enables GitHub Actions billing or calls an LLM provider.

## Source and prerequisite gates

Use an authorized Android SDK 34, build-tools 34.0.0 or newer, JDK 17+, and the repository's Gradle wrapper. Keep the whole checked-out `app/` Gradle project together; do not launch concurrent builds from two IDE terminals.

Run from the outer `app/` directory:

```bash
bash tests/verify-zero-cost.sh release-verification.md
bash build-local-apk.sh
```

The local no-cost verifier executes 9 mocked build cases, 4 concurrency and termination cases, 9 consent-source checks, and conditional Kotlin/privacy checks where the tools are available. Its return values are 0 when the selected gates all pass, 1 for any failure, and 2 when any gate is blocked (including absence of SDK 34 or requested Android build). Do not turn blocked into pass.

## Serialization and cancellation

The script atomically creates `app/.lola-apk-build.lock` before touching output files. A concurrent invocation exits with a clear error; it must not archive, overwrite, remove, or announce the first build's APK. Normal exit, errors, and SIGTERM/SIGINT attempt to remove the lock.

If the process is forcibly killed by SIGKILL or the phone loses power, the lock may remain. This is intentional fail-closed behavior: **do not automatically remove the directory based on a guessed PID**. First ensure no relevant build or Gradle process remains active, and that a previous shell/IDE session is no longer running. Only then remove the **empty lock directory** using the IDE terminal's `rmdir .lola-apk-build.lock` or the file manager. Never recursively delete it while a build is active.

## Artifact provenance

The current intended output, only after a successful verified build, is:

- `app/out/lola-aigentic-debug.apk`
- `app/out/lola-aigentic-debug.sha256`

Older output files are moved to timestamped `app/out/archive/` before new verification starts. Archived APKs are **not** evidence of the latest source build. A failed build should not leave a new canonical APK or checksum. Check that the full console log reports successful unit tests, Android lint, assembleDebug, apksigner, zipalign and checksum verification.

The script can optionally verify device installation and activity launch with `LOLA_VERIFY_INSTALL=1` and a working authorized adb device. On an Android-only phone, a manual APK installation through Files is possible, but success must be observed and recorded separately. Avoid uninstalling an existing LOLA package until private chat history, Work files, and provider settings have been backed up.

## Required release evidence (currently missing)

Capture source commit SHA, Gradle unit test and lint outcomes, actual APK filename and SHA-256, apksigner/zipalign results, Android installation and launch, main/mini/overlay chat smoke tests, Work import persistence, and privacy consent/no-egress tests. A model-less deterministic L0 chat is not an offline generative LLM. The isolated LiteRT-LM pilot remains experimental and does not make the production build offline-generative.

No paid GitHub Actions, billing changes, production deployment, or merge is authorized by this guide. Keep issue [#231](https://github.com/mohd012z/lola/issues/231) open until runner provisioning is independently confirmed.
