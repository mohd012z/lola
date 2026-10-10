# APKTool / JADX / Smali verified workflow

Source reference: https://novaden.dev/collections/mobile/apktool/

## Existing LOLA components
- `lola_toolchain.py` / `toolchain.json`: managed APKTool; tool availability checks.
- `lola_android_converter.py`: optional external Baksmali, Smali, JADX adapters.
- `lola_universal_converter.py`: representation detection and conversion planning.
- `analyze-apk.py`: APK metadata and manifest analysis.
- `app/`: Android Kotlin runtime; desktop/Termux executables are not bundled automatically.

## Evidence-based capability states
- DECLARED: code path or documentation exists.
- AVAILABLE: required executable or embedded library resolves.
- VERIFIED: conversion was executed on a known authorized fixture and outputs checked.
- FAILED: test executed but failed, with diagnostic evidence.
- UNSUPPORTED: no compatible engine available.

Never report DECLARED or AVAILABLE as VERIFIED.

## Authorized workflow
1. Select an APK with user authorization and preserve its SHA-256.
2. Validate ZIP structure, entry count, duplicate paths, and resource limits.
3. Decode a disposable workspace using a compatible APKTool engine.
4. Index decoded AndroidManifest.xml, resources, Smali and original assets.
5. Use JADX only for reconstructed, potentially incomplete Java-like source.
6. Show a diff and require confirmation before modifying user-owned project files.
7. Build in an isolated workspace and verify outputs; sign only with an authorized key.
8. Record tool versions, inputs, stdout/stderr, exit codes, hashes and test evidence.
9. Do not package imported proprietary APK assets in public releases.

## Critical limitations
- APKTool/Baksmali cannot reconstruct original Kotlin/Java source comments.
- ELF native libraries are not Smali.
- Python/Termux wrappers do not imply an on-device Android library integration.
- Rebuilding and signing do not establish Play Protect acceptance.
- Do not bypass licensing, certificate validation, root checks or security protections.

## Acceptance criteria for a future integrated adapter
- Synthetic APK and DEX fixtures pass decode/inventory tests.
- Missing external tools return explicit unsupported results.
- Timeouts and malformed archives return bounded errors.
- Round-trip results compare structural metadata; do not promise byte-identical outputs.
- Android CI verifies Gradle dependency resolution and instrumentation tests.
