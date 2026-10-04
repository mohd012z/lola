# Android MNN Benchmark Runner v2 Migration

The Android benchmark runner now emits `DeviceBenchmarkManifestV2`.

## Identity
A run is bound to:
- Android device identity
- complete declared diffusion resource set and aggregate hash
- observed runtime version and backend
- pinned runtime revision
- precision, memory mode, transformer-fuse state
- width, height, steps, seed
- validated artifact hash/size
- elapsed time and RAM/storage observations

## Failure ordering
Resource identity is resolved before execution. A missing declared resource therefore fails before native inference is invoked.

## Compatibility
Schema v1 remains importable and constructible for stored evidence/readers during migration. New Android MNN benchmark runs use schema v2.

## Authority
The runner still does not validate artifacts or qualify engines. Its `execute_validated` callback represents the existing ProviderRuntime + ImageArtifactValidator authority.

## Next gate
After CI/merge verification, pin the exact MNN source revision/build inputs and replace the fail-closed native ABI stub behind the existing interface. Physical-device capability remains unproven until a real validator-approved artifact and v2 manifest are captured.
