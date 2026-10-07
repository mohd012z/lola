# AURA Engine Capability Probe Design

## Intent
Add a cheap, non-generative preflight that determines whether a concrete local image backend is structurally runnable before AURA spends RAM, model-load time, battery, or thermal budget on benchmark execution. The probe reports evidence; it never promotes an engine, executes generation, validates output, or changes CognitiveEpisode authority.

## Target
The first concrete candidate is an MNN-based Android/local image backend, but the probe contract is engine-neutral. MNN-specific inspection belongs in an adapter implementation, not AURA core.

## Architecture
`Kernel_AI -> AURA -> Candidate Registry -> EngineCapabilityProbe -> ProbeEvidence -> BENCHMARK gate -> Engine Adapter -> generation -> validator -> telemetry -> qualification -> adaptive selector`

## Probe contract
A probe returns immutable, schema-versioned evidence with:
- engine_id
- runtime_available: TRUE/FALSE/UNKNOWN
- model_present: TRUE/FALSE/UNKNOWN
- architecture: normalized machine/ABI string or UNKNOWN
- accelerator: CPU / OPENCL / NNAPI / GPU / UNKNOWN as reported by the adapter
- accelerator_available: TRUE/FALSE/UNKNOWN
- model_bytes: measured integer when a configured model path can be safely measured, otherwise UNKNOWN
- backend_version: optional non-secret version string
- reasons: deterministic diagnostic codes
- timestamp/schema version

UNKNOWN is a first-class value and must never be converted into TRUE.

## Security boundary
The probe may inspect only explicitly configured executable/library/model paths and safe platform metadata. It must not recursively scan user storage, enumerate unrelated files, read prompts, image contents, credentials, environment dumps, network configuration, or personal identifiers. Paths are configuration inputs but persisted evidence should use engine/model identities rather than full private filesystem paths.

## Cost boundary
Probe must be cheap and bounded:
- no model inference
- no full model load
- no network access
- no package/model download
- bounded subprocess timeout if an adapter needs a version/capability command
- file size via metadata/stat only

## MNN adapter probe
`MnnCapabilityProbe` should initially support configured evidence only:
1. verify configured MNN executable/library presence when applicable;
2. verify configured model root/file presence;
3. measure model bytes using safe metadata for explicitly configured files;
4. report platform architecture;
5. determine OpenCL availability only from an explicit MNN capability command/API when available; otherwise UNKNOWN;
6. report MNN version when safely queryable; otherwise UNKNOWN.

The adapter must not claim Android OpenCL/GPU support merely because the device architecture is Android/ARM64.

## Benchmark admission
Probe evidence is a hard precondition for BENCHMARK execution when a concrete engine requires local runtime/model assets:
- runtime FALSE -> block benchmark
- model FALSE -> block benchmark
- explicitly required accelerator FALSE -> block benchmark
- UNKNOWN accelerator -> allowed only when accelerator is optional; otherwise block
- probe exception/timeout -> fail closed for that candidate, without affecting other candidates

Passing the probe does not mean QUALIFIED. It means only `READY_FOR_BENCHMARK`.

## Production admission
Probe evidence cannot directly make an engine production eligible. Production still requires existing qualification and adaptive-selection gates. A previously QUALIFIED engine whose runtime/model later becomes unavailable is immediately ineligible until the probe is healthy again.

## State model
`UNPROBED -> PROBE_BLOCKED | READY_FOR_BENCHMARK -> UNKNOWN qualification -> QUALIFIED | REJECTED`

Probe and qualification states remain separate to prevent structural readiness from being mistaken for measured reliability/performance.

## Cache
Probe evidence may be cached briefly by engine/model identity to avoid repeated filesystem/version checks. Cache must be invalidated when configured runtime/model identity changes. No generated media or prompt data enters this cache.

## Failure model
- runtime missing -> PROBE_BLOCKED
- model missing -> PROBE_BLOCKED
- required accelerator unavailable -> PROBE_BLOCKED
- required accelerator unknown -> PROBE_BLOCKED
- optional accelerator unknown -> READY_FOR_BENCHMARK using permitted fallback policy
- timeout -> PROBE_BLOCKED with timeout reason
- malformed adapter response -> PROBE_BLOCKED
- unrelated probe failure -> does not mutate AURA job/evidence state

## Acceptance criteria
1. Probe never performs image generation or full model loading.
2. Missing runtime/model is detected before benchmark execution.
3. UNKNOWN accelerator capability is never promoted to available.
4. MNN-specific logic stays outside AURA core.
5. Probe records contain no prompts, generated images, credentials, or private path dumps.
6. Passing probe yields READY_FOR_BENCHMARK only, never QUALIFIED.
7. Existing telemetry/qualification/adaptive selector remain authoritative.
8. Tests cover missing runtime/model, unknown accelerator, required-accelerator failure, timeout/malformed response, and cache invalidation.

## Deferred
Model download/installation, JNI integration, Android permission/UI work, thermal/battery probing, peak-RAM measurement, semantic image-quality evaluation, LAN/remote execution, image-to-image, and video generation.