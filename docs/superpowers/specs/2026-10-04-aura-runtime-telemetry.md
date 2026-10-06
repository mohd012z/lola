# AURA Measured Runtime Telemetry Design

## Intent
Replace guessed image-engine resource assumptions with compact measurements gathered from actual LOLA executions. Telemetry informs future engine selection but never overrides ExecutionCapsule constraints, provider validation, or cognitive verification authority.

## Architecture
`DeviceProbe -> RuntimeSnapshot -> EngineProfile preflight -> Engine execution -> TelemetrySample -> TelemetryStore -> ProfileEstimator -> measured EngineProfile`

AURA uses measured profiles only after a minimum evidence threshold. Until then the engine remains UNKNOWN/unproven for adaptive selection.

## Measurements
Per execution sample:
- engine_id and capability
- success/failure class
- monotonic startup/execution elapsed milliseconds
- artifact byte size
- available RAM/storage snapshot when measurable
- timestamp and schema version

No prompt text, generated image bytes, credentials, environment dump, or user identifiers are stored in telemetry.

## Compact storage
TelemetryStore retains bounded rolling aggregates plus a small recent sample ring. Default limits:
- 32 recent samples per engine/capability
- aggregate counters retained after old samples are evicted
- schema-versioned JSON-serializable records

The store tracks count, successes, failures, mean elapsed time, maximum observed elapsed time, mean artifact size, and maximum artifact size. Percentiles are deferred until enough evidence exists and a compact estimator is justified.

## Device probing
DeviceProbe is best-effort and stdlib-first. Unsupported measurements return UNKNOWN rather than invented values. Probe failure must never fail generation. Initial implementation may expose storage via `shutil.disk_usage`; RAM remains optional/UNKNOWN where a portable stdlib measurement is unavailable.

## Profile estimation
ProfileEstimator converts evidence into an EngineProfile only when:
- successful sample count >= 3
- capability matches
- measurements needed for a field exist

Estimated latency is conservative: maximum observed successful elapsed time, not the mean. Storage/model footprint is not inferred from artifact size. RAM requirement is not invented from free-memory snapshots. Those fields remain explicit UNKNOWN/0 until a future engine-specific probe measures them correctly.

Quality is not inferred from successful execution. Existing quality policy remains explicit until a semantic/image-quality evaluator exists.

## Runtime integration
Telemetry wraps ProviderRuntime execution at the engine boundary without changing verification semantics. Recording occurs after success or normalized failure. Telemetry exceptions are swallowed into diagnostics/logging and cannot change a successful generation into failure.

## Privacy and security
- no prompt or reference contents persisted
- no model secrets or environment values persisted
- no network transmission
- bounded records only
- engine IDs are configuration identities, not arbitrary filesystem paths

## Failure behavior
- device probe unavailable -> UNKNOWN measurement
- telemetry write failure -> generation result unchanged
- malformed stored sample -> reject/skip sample, do not poison profile
- insufficient samples -> no adaptive profile
- failed generations contribute reliability counters but do not define successful latency profile

## Acceptance criteria
1. Successful and failed engine executions produce compact samples without prompt/image content.
2. Recent samples are bounded while aggregate counters remain correct.
3. Three successful samples can produce a conservative measured latency profile.
4. Unsupported RAM measurement remains UNKNOWN rather than guessed.
5. Telemetry failure cannot alter AURA job/evidence outcome.
6. Existing AURA and full LOLA tests remain green.

## Deferred
GPU/NNAPI/NPU probing, model-file footprint discovery, thermal/battery measurements, semantic quality scoring, percentile sketches, LAN telemetry, remote telemetry, and automatic LAN delegation.