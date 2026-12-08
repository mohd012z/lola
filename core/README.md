# LOLA Unified Core — phase 1

Base: 17e6ea540e2ea08376e0b620a7e9c9240322a6c9. Staging only. No release, paid provider or deployment.

## Implemented in this change
- Move MSA.LOLA ResourceGovernor and its existing regression tests unchanged to a shared source tree compiled by both Gradle projects.
- Aigentic uses that policy at the local request boundary, with Android RAM, battery, thermal and process-state observations.
- Denied local requests fail explicitly; allowed requests cap context, CPU threads and generated tokens. Existing model lock and private routing remain.
- On denied requests, unload a known resident model when the policy requests it.
- Snapshot is not continuous monitoring; it is not a model-fit guarantee. The conservative governor can reduce engineering output (32–256 tokens). Chunked continuation and token-budget UX are a later task.

## Target architecture (not yet implemented)
One Android host package with a Compose Native interface and Aigentic interface, one process-owned inference service, one native JNI implementation, a model registry and request scheduler, one private brain repository, isolated conversation IDs and scoped local workspace access. Existing package IDs stay intact during migration. No cross-package shared UID or automatic history upload. If both old APKs are installed, their engines and data remain separate until explicit migration.

Order:
1. Shared resource policy and tests.
2. Compare both JNI contracts, preserve streaming, cancellation, chat templates and context ownership; consolidate one backend.
3. Consolidate Aigentic BrainMemory, scoped workspace, agent/tool registry and evidence into a transaction-safe repository. Preserve separate histories and import/export migration.
4. Integrate both UI surfaces into a single host, with lifecycle-aware scheduling and explicit provider opt-in.
5. Build both existing apps, run regression tests, then verify on ARM64 with two real GGUFs, airplane mode, switching, cancellation, context isolation, model residency, RAM and thermal telemetry.

No real GGUF or device result is implied by this source change. No merge to main.
