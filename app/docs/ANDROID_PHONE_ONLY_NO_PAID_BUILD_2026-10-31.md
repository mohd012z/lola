# LOLA Aigentic — Android-phone-only build (no paid CI, no GGUF)

## Status and safety boundary

This is a **build procedure**, not a claim that an APK was built. Draft [PR #239](https://github.com/mohd012z/lola/pull/239) holds the provider-first Aigentic changes; original PR #230 is preserved, unmerged. GitHub issue #231 records runner initialization failures (no executed build steps). Keep CI spending disabled and do not merge on source review alone.

LOLA Aigentic does **not need GGUF model downloads**: leave the optional legacy Model Store unused. L0 local tools are deterministic and offline (not a generative LLM); real model chat needs a user-enabled compatible provider and the provider's available quota/billing.

## Verified compatibility inputs

- Project wrapper: **Gradle 8.7** at `app/gradle/wrapper/gradle-wrapper.properties`.
- Android Gradle Plugin: **8.5.2**; Kotlin plugin: **1.9.24**; compile SDK **34**, build-tools **34.0.0**, Java source/target **17**.
- Android's official AGP 8.5 compatibility table requires Gradle 8.7, SDK build-tools 34.0.0 and JDK 17.
- **Code on the Go** is the actively maintained Android-device IDE successor to archived AndroidIDE. The provider publishes its own compatibility requirements, including AGP 7.3 through 9.3.1, Android 9+, supported ARM processors, approximately 3.5 GB free device storage and a preference for 4 GB free RAM. It ships JDK 21.
- An AGP version being in the supported range **does not prove this specific project builds**. No CoGo build of PR #239 has been observed.

Official installer/docs: https://appdevforall.org/code-on-the-go/
Source/release notes: https://github.com/appdevforall/CodeOnTheGo
Android AGP compatibility: https://developer.android.com/build/releases/agp-8-5-0-release-notes

## A) Prepare the app source on the phone

1. Install **Code on the Go** from the maintained project's official installer above; use its recommended ARM64 package if your device is ARM64.
2. Complete its initial toolchain setup. This may initially download Android SDK/Gradle dependencies over the network, but does **not use paid GitHub Actions or model APIs**.
3. On the phone, open [LOLA GitHub repo](https://github.com/mohd012z/lola) in a browser. Select branch `fix/pr230-clean-provider-chat-20261031` from the branch selector, then **Code → Download ZIP**.
4. Extract the ZIP in the phone's Files app. Open the extracted `app/` directory (the one with `settings.gradle.kts`, `gradlew`, `gradle/`, `app/`) as a **Gradle project** in Code on the Go. Do not open the nested `app/app/` as project root.
5. Do not delete existing LOLA app data. This branch contains no tested migration or replacement APK.

## B) Build without paid runners

In Code on the Go's Gradle task runner or terminal, run these tasks in the opened **project root**:

```bash
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace
./gradlew :app:lintDebug --no-daemon --stacktrace
./gradlew :app:assembleDebug --no-daemon --stacktrace
```

If the app's integrated toolchain lacks shell execution, invoke the **testDebugUnitTest** and **assembleDebug** tasks using its Gradle task UI instead.

- First command **must pass** to claim repository Android JVM test execution.
- Second command **must pass** to claim Android lint verification; treat lint errors as a release blocker.
- Third command **must pass** to claim APK compilation.
- Resulting debug APK, *if both gates pass*: `app/build/outputs/apk/debug/app-debug.apk` relative to the opened `app/` project root.
- The project also provides `build-local-apk.sh`, which checks platform 34 and uses an installed compatible SDK build-tools pair (prefers 34.0.0, accepts 34+), then runs tests, **lint**, APK assembly, signature/alignment and checksum validation. Run it only where those SDK verification binaries are actually installed and available.
- If the IDE uses an incompatible toolchain, capture the **first full Gradle exception**. Do not upgrade AGP/Kotlin/Gradle blindly, and do not mark a failed build green.

## C) Verify artifact and install

In a toolchain that includes Android SDK build-tools `apksigner` and `zipalign`:

```bash
apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk
zipalign -c 4 app/build/outputs/apk/debug/app-debug.apk
sha256sum app/build/outputs/apk/debug/app-debug.apk
```

The SDK tools' executable paths may differ inside Code on the Go; use the installed binaries, **not** untrusted APK verifier downloads.

On the **same phone**, use its Files app to open the generated APK and complete the device's standard package-install prompt. No PC or ADB is required for this manual install. Installation and post-install behavior must still be **observed**; a successful build is not proof of installation.

If Android reports a signing-key conflict with an existing LOLA installation, **do not uninstall the existing app without backing up its locally stored work documents, sessions, and credentials**.

## D) Manual device smoke checklist

- [ ] App installs and launches, no crash or WebView blank page.
- [ ] Provider list loads, new provider is disabled by default, editing with blank key retains the credential.
- [ ] Disabled provider never causes an outgoing API request; L0 clearly says it is **not** a language model.
- [ ] Create a chat, switch chats, send twice rapidly, and verify messages remain in their intended sessions.
- [ ] Import a bulk selection of documents; the UI stays responsive and original filenames persist after app restart.
- [ ] Import a file with HTML/SVG content; preview does **not** execute JavaScript or access native bridge functions.
- [ ] Agent file read without consent stays local; approving sharing for one request does not persist approval to the next.
- [ ] Mini chat works without duplicate sends; overlay permissions are requested by normal Android dialogs.
- [ ] Optional native GGUF inference is **not** claimed by this Aigentic module.

## Release-gate record

As of 2026-10-31:
- Source changes: committed to draft PR #239, **not merged**.
- GitHub Actions on this branch: no workflow runs observed.
- Previous standalone JVM harnesses: targeted logic only; not full Android Gradle/JUnit.
- Real repository unit test, Android lint, APK compilation, signature/alignment and on-device installation: **UNVERIFIED**.
- No paid CI, cloud API or GGUF model download is necessary to **try** these steps.

**Release decision: HOLD** until the above real execution gates and device smoke checklist pass.
