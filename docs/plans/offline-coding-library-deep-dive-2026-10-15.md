# LOLA offline coding library and on-device build deep-dive

Status: source inventory and capability catalog committed; actual compiler/editor integration NOT implemented.

## Existing LOLA constraints

- `android/app` uses Kotlin/Compose with a CMake GGUF native runtime and targets arm64-v8a/x86_64; it currently lacks an embedded Android compiler and editor dependency.
- `app/app` is a separate WebView Work application with offline first-page ML Kit OCR. It is not automatically included in the Compose APK.
- PR #209 introduces a source indexer but it is not connected to Work UI or a compiler. Avoid claiming universal language compilation.
- Do not commit gigabytes of compiler binaries or arbitrary third-party code to the repository. Use pinned, reproducible artifacts with SHA256, SBOM, licenses and ABI/API compatibility.

## Recommended library tiers

| Tier | Libraries | Outcome | Caveat |
|---|---|---|---|
| Editor | sora-editor, Tree-sitter + grammar packs | Editing, highlighting, symbols | Android packaging and grammar licenses |
| Analysis | Eclipse JDT, language servers, ripgrep-equivalent search | Java diagnostics, navigation | LSP processes need isolated runtime |
| Code intelligence | local GGUF via llama.cpp + indexed source | Explain, patch, review | Model size/RAM/context and hallucinations |
| Git | JGit, diff/patch | Local version history, rollback | Scope filesystem permissions |
| Java APK | ECJ/JDT, AAPT2, D8/R8, apksig | Narrow Java Android APK build | Needs platform android.jar and compatible binaries |
| Kotlin APK | Kotlin compiler + Android-compatible runtime + Compose plugin | Kotlin/Compose build | Much heavier; proof required on ART |
| Native | Clang/LLVM, CMake, Ninja | C/C++ builds | Native ABI toolchain, sysroot, storage |
| Python | CPython Android build + wheelhouse | Offline Python scripts/tests | Native wheels and isolation |
| Web | Node.js + local npm cache or bundled JS runtime | JS/TS builds and tests | Runtime/ABI + dependency closure |

## Reference implementations, not code to copy without review

- https://github.com/blamspotdev/j-code-android — MIT project with embedded Linux/proot and LSP; large runtime footprint.
- https://github.com/FifiLeih/FoldCode — modular offline extension packs for language toolchains; validate project license and actual supported devices.
- https://github.com/sanjarAmin/AIDE-OS — on-device Java APK path ECJ -> D8 with aapt2; GPL-3.0-or-later: architecture reference, not drop-in copy for differently licensed project.
- https://github.com/ThemooXi/CodeAssite-app — incremental build architecture, ECJ/D8/apksigner; inspect license and actual maturity.
- https://github.com/AndroidIDEOfficial/AndroidIDE — archived GPL-3.0 reference, not a maintained upstream dependency.
- https://github.com/termux/android-build-tools — AOSP resource tools for Android, subject to target ABI compatibility.

## APK packaging approach

1. Base APK: chat, workspace picker, code editor, source index, GGUF inference, SQLite FTS and read-only offline docs.
2. Installable offline packs: Java build pack, Python pack, Web pack, C/C++ pack, Kotlin/Compose pack. Import through SAF; validate signature/hash and explicit license; show actual ready/not installed state.
3. Never assume desktop Android SDK tools run on Android ARM64. Every executable must be built for the target Android environment or run as verified JVM code.
4. Java APK pipeline (first target): resources -> AAPT2 -> ECJ/JDT -> D8 -> APK package -> apksig -> install via Android package installer with user consent.
5. Preserve build logs, input hashes, compiler versions, test results, APK SHA256, and reproducible build manifest.
6. Add secure workspace copy, backup and approval before generated patch or build. Do not allow arbitrary imported code to execute with LOLA app privileges.
7. In LOCAL_ONLY mode never invoke external AI. In AUTO mode offer external review only after a bounded local repair attempt, and only after the user approves the exact redacted content.

## Release verification

- Unit tests for catalog and parser/index boundaries.
- Exact-commit Gradle build on GitHub CI.
- Real Android device in airplane mode: import project, edit, index, compile a minimal Java Android sample, sign and install test APK; compare build logs.
- Separate explicit tests for Kotlin, C/C++, Python and Web. Do not mark a language supported until that language's full toolchain passes.
- RAM/storage/thermal tests, low-storage failure, cancellation, malicious ZIP/project, symlink traversal and secret redaction.

## Dependency integration decision

Start with editor + parser + JGit + safe diff and read-only code agent. Then implement Java-only APK builder with a pinned AAPT2/ECJ/D8/apksig pack. Delay Kotlin/Compose and arbitrary-language on-device builds until proof on real device. Avoid GPL source incorporation without a license decision.
