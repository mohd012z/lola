# AURA MNN Real-Device Benchmark Gate

This gate separates repository contract tests from evidence of actual MNN inference.

## Required evidence
A real run must record:
- Android/host OS version, architecture/ABI and device model
- MNN runtime version and actual backend (`CPU`, `OpenCL`, etc.)
- model name, byte size and SHA-256
- width, height, steps and seed
- validated generated artifact SHA-256 and byte size
- end-to-end elapsed time
- available RAM/storage before and after when observable
- bounded diagnostic on failure

## Flow
`device -> capability probe -> explicit BENCHMARK -> MNN runtime/model -> generated artifact -> ImageArtifactValidator -> ArtifactEvidence -> telemetry -> DeviceBenchmarkManifest -> qualification`

## Rules
1. Model files stay outside the repository. The manifest stores identity/hash/size only.
2. A successful process exit without a validator-approved artifact is a failed benchmark.
3. CI fake bridges are contract tests and must never be entered as real-device benchmark evidence.
4. Backend is observed evidence; ARM64 does not imply OpenCL.
5. One successful run does not automatically qualify the engine. Existing qualification policy remains authoritative.
6. Failure evidence is retained; failed attempts are not silently discarded.
7. Prompt text is not required in persistent benchmark evidence. Parameters and hashes are sufficient for the initial gate.

## Android JNI handoff
The future `AndroidJniMNNBridge` must preserve the existing MNN bridge/provider contract. JNI owns transport into native MNN; it does not gain validation, telemetry, or qualification authority.

## Operational acceptance
LOLA may claim real text-to-image execution only after at least one actual compatible MNN runtime/model/device run produces an artifact accepted by `ImageArtifactValidator` and represented by a `DeviceBenchmarkManifest`. Production routing still requires the existing qualification threshold and selector rules.
