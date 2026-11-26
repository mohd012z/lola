# LOLA database and ARM64 verification gate

Audit baseline: da000a039818818979cb61314e674d6b03435cb8.

## Runner failure
Code Doctor run 45768540058, job 139735310080, runner_id=0, steps=[], recorded duration two seconds; job log download returns 404 BlobNotFound. This is a pre-step failure, not a confirmed source defect. Check Actions billing/usage, runner availability and account restrictions. Do not change billing or bypass tests. Existing Code Doctor workflow is deliberately unchanged because the runner failure is not proven to be a YAML or application defect.

## Local verification (no Telegram network)
- 8 JVM encryption checks passed; BackupCipher.kt blob 109b944ad8b0f7197e0fbd2577dab520e390e776.
- 14 JVM policy checks passed; TelegramBackupRules.kt blob 3d75e17262d8b647aa8a4773a40eca180c887991.
- 7 host SQLite checks passed, exercising the actual SQL schema, foreign key, scoped ordered query, persistence and rollback semantics from ChatDatabase.kt (blob 3ded49dccac8653e74cdb53b1742d0c05189aaf5). This is not execution of Android ChatDatabase.
- Android Robolectric and mock transport JUnit tests are included but unexecuted in the local environment.
- Local environment lacks Gradle, SDK, NDK and ADB; dependency download failed DNS resolution. No APK produced.

## Build
The existing Android APK workflow now contains an explicit opt-in ARM64 job on the feature branch. First verify included Actions minutes and artifact quota and that paid overage is disabled. GitHub may require workflow_dispatch to exist on the default branch; do not merge merely to enable dispatch. A local Android SDK/NDK + Gradle 8.9 + JDK17 runner is the other option. With pinned llama.cpp available, run from android/:

    gradle -PlolaArm64Only=true :app:testDebugUnitTest --stacktrace
    gradle -PlolaArm64Only=true :app:assembleDebug --stacktrace

The job requires a signed com.msa.lola APK, ARM64 native library, no x86/x86_64/armeabi-v7a libraries, commit record, signature report and SHA256SUMS. Artifact upload must succeed. A package verification is not physical installation or inference verification. Emulator/ARM64 device tests must remain separate.

## Security and limits
Telegram backup requests remain explicit; no automatic retry or live calls during testing. Destination policy checks bot identity, group ID, title, lack of public usernames, membership identity and acknowledgment. Envelope validation checks framing only; cryptographic authenticity is checked on decryption. Pairing discovery does not consume update offsets. No remote file backup, topic creation, automatic synchronization, or live pairing is implemented in this milestone.
