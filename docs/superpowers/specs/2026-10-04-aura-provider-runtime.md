# AURA Provider Runtime Design

## Intent
Build the first executable provider boundary behind AURA-SEED without changing Kernel_AI's semantic authority. Success means LOLA can route a capability to a deterministic provider, execute it, validate the returned artifact independently, record evidence through the existing episode bridge, and fail closed when provider output or state is invalid.

## Scope
This slice implements the provider runtime contract and one deterministic mock provider only. It does not add Stable Diffusion, ComfyUI, Grok, OpenAI, or video-generation dependencies. Real image/video adapters are subsequent slices once this boundary is proven by CI.

## Architecture

`Kernel_AI -> ExecutionCapsule -> AuraSeed selection -> ProviderRuntime -> ProviderAdapter -> ProviderResult -> ArtifactValidator -> Evidence -> AuraEpisodeBridge -> CognitiveEpisode`

A provider may create bytes/data but cannot declare its own output verified. Provider completion is an operational fact; LOLA validation is a separate authority boundary.

## Components

### ProviderAdapter
A narrow protocol exposing provider identity, capability declarations, and `execute(request) -> ProviderResult`. The runtime checks that the selected provider ID and requested capability agree with AURA's registered provider contract.

### ProviderRequest
Immutable execution input containing job ID, capability, goal, hard constraints, references, and a capsule fingerprint. It deliberately excludes mutable episode internals and unrelated conversation history.

### ProviderResult
Untrusted provider output containing provider ID, capability, media type, payload bytes, metadata, and provider diagnostics. It contains no `verified` field.

### ArtifactValidator
Independent deterministic validation for this slice. It checks non-empty payload, declared media type, payload size limit, SHA-256 identity, and required metadata. Later media-specific validators can extend the evidence ladder without changing provider adapters.

### ArtifactEvidence
Trusted runtime-produced evidence containing content hash, byte length, media type, provider ID, capability, validator identity, and validation outcome. Only successful validation supplies evidence IDs to the episode bridge.

### DeterministicMockProvider
A dependency-free provider used only to prove orchestration. Given the same canonical request it returns the same payload and metadata, enabling reproducible tests and artifact hashes.

## State and authority rules
1. Kernel_AI remains semantic authority; AURA does not rewrite the ExecutionCapsule.
2. AURA provider selection must happen before runtime execution.
3. Runtime transitions a job `QUEUED -> RUNNING` before provider invocation.
4. Provider success transitions `RUNNING -> VALIDATING`; it never transitions itself.
5. Independent validation success transitions `VALIDATING -> COMPLETED` with evidence IDs.
6. Provider or validation failure transitions to `FAILED` with no positive evidence.
7. A provider result with mismatched provider ID or capability fails closed.
8. Empty or oversized payloads fail validation.
9. Execution of a terminal job is rejected; idempotent job creation remains AURA-SEED's responsibility.
10. No network access is introduced by the mock provider.

## Storage and memory
This slice does not persist full artifacts. The validated payload exists only for the call and the durable episode receives compact evidence identifiers/metadata. A later CAS slice will own artifact persistence and reproducibility classes. This keeps the first runtime small and prevents storage semantics from becoming coupled to provider execution.

## Failure model
- Provider exception -> FAILED, reason normalized; no verification evidence.
- Contract mismatch -> FAILED; provider output discarded.
- Empty/oversized artifact -> FAILED at validation.
- Invalid state transition -> existing AURA state machine rejects it.
- Duplicate execution of completed/failed jobs -> rejected.
- Episode bridge receives only meaningful state changes.

## Test strategy
TDD tests cover deterministic execution, provider/capability mismatch, empty payload, size limit, provider exception, valid evidence generation, episode VERIFIED outcome only after validation, and terminal-job re-execution rejection. Full repository pytest remains the regression gate.

## Non-goals
Real model inference, GPU scheduling, network APIs, streaming progress, CAS persistence, semantic image-quality scoring, and video frame validation are explicitly deferred.

## Acceptance criteria
- End-to-end mock execution reaches VERIFIED only after independent validation.
- No provider can self-verify.
- Failure paths create FAILED episodes without positive evidence.
- Same request produces stable mock artifact hash.
- Existing AURA tests and full LOLA suite remain green.
