# Files required for LOLA offline coding Work

## Minimum user-supplied workspace

- Project source tree and configuration: `*.kt`, `*.java`, `*.py`, `*.js`, `*.ts`, `*.html`, `*.css`, `*.c`, `*.cpp`, `*.h`, etc.
- Build manifests: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `pyproject.toml`, `requirements.txt`, `package.json`, `CMakeLists.txt` as relevant.
- Local tests, sample inputs, expected outputs, interface definitions, README and architectural documentation.
- Local GGUF coding model (compatible architecture/quantization/tokenizer; verify on target device), with hash, license and size. Model is imported separately unless APK size and licensing permit bundling.
- Offline dependencies: Gradle/Maven caches or packaged AAR/JAR; Python wheels/runtime if supported; NDK/CMake toolchains and native libraries; Java/Kotlin compilers and build tools for on-device compilation. The APK must not claim it can compile projects without these components.
- Optional local reference docs: language API manuals, SDK docs, project specifications, known-good examples and troubleshooting manuals; index by filename and source location.

## Do not import into AI context or external providers by default

`.env`, credentials, private keys, keystores, tokens, personal data, production database dumps, and binary build artifacts. Use denylist + allowlist, size caps, and per-file consent. Retain originals; modifications go through diff/review and backup.

## Phone-specific limitation

Offline code generation, code editing, static analysis and patch creation are feasible with a suitable GGUF and workspace parser. Building arbitrary Android APKs or native projects *on the phone* additionally requires a compatible toolchain, dependencies, available RAM/storage, and an isolated execution environment. Desktop or GitHub Actions builds are distinct from true on-device offline compilation.

## Suggested in-app file organization

`LOLA/Models/` GGUF + metadata; `LOLA/Workspaces/<id>/` selected project reference and working copy; `LOLA/Library/` indexed manuals and docs; `LOLA/Indexes/` SQLite/FTS; `LOLA/Outputs/` generated patches and reports; `LOLA/Tests/` fixtures and results; `LOLA/Backups/` versioned recoverable snapshots. Use Android app-private storage for indexes/secrets and SAF grants for external files; don't assume direct filesystem paths to SAF folders.
