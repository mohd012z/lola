# AURA Adaptive Engine Selector Design

## Intent
Select the best proven image engine for a request and current device without allowing UNKNOWN or REJECTED engines to become silent production defaults. Selection consumes qualification, measured profiles, device budget, and explicit policy; it does not execute engines or alter verification authority.

## Architecture
`Capability request -> Candidate registry -> Qualification gate -> Device budget -> Measured profile -> Ranking -> Selection -> ProviderRuntime -> Validation/Evidence -> Telemetry -> Re-qualification`

## Modes
### PRODUCTION
Only QUALIFIED engines may be selected automatically. UNKNOWN and REJECTED engines are excluded.

### BENCHMARK
UNKNOWN engines may be selected explicitly to gather qualification evidence. REJECTED engines remain excluded unless an explicit future administrative reset/requalification mechanism is added.

There is no implicit fallback from PRODUCTION to BENCHMARK.

## Hard gates before ranking
1. Requested capability must be advertised.
2. Qualification state must be permitted by mode.
3. Candidate must have a measured/configured EngineProfile.
4. Candidate must fit DeviceBudget.
5. Candidate must meet ExecutionCapsule quality floor when quality evidence/configuration exists.

Failure of any hard gate excludes the candidate. If no candidate survives, selection raises a fail-closed no-engine result.

## Ranking
Among surviving candidates, rank deterministically by:
1. configured policy priority
2. higher measured reliability
3. higher configured/evidenced quality
4. lower conservative measured generation latency
5. lower measured/configured resource demand where known
6. stable engine_id tie-break

Hard constraints always dominate ranking preferences.

## Hysteresis / anti-thrashing
When a currently selected QUALIFIED engine remains eligible, a challenger does not replace it for marginal differences. Switching requires a configurable improvement threshold over the current engine's measured generation latency and sufficient evidence. Default proposed threshold: 15% faster conservative measured generation latency, with both candidates meeting all other gates.

If the current engine becomes REJECTED, unavailable, capability-incompatible, or outside device budget, hysteresis does not protect it; selection immediately chooses another eligible engine or fails closed.

## Reliability evidence
QualificationResult success_rate is consumed as measured reliability. Selector does not recompute or reinterpret raw telemetry. Qualification remains the authority for QUALIFIED/UNKNOWN/REJECTED state.

## Quality
Selector consumes EngineProfile quality but does not infer semantic image quality. Until a quality evaluator exists, quality remains configured evidence/policy and must not be represented as measured visual quality.

## Privacy and authority
Selector receives engine IDs, capabilities, qualification summaries, profiles, budgets, and policy only. It does not inspect prompt text, generated images, credentials, references, or environment data. It cannot mark artifacts valid or episodes verified.

## Failure model
- no QUALIFIED production candidate -> fail closed
- UNKNOWN candidate in production -> exclude
- REJECTED candidate -> exclude
- missing profile -> exclude
- device budget mismatch -> exclude
- quality floor mismatch -> exclude
- current engine invalid -> bypass hysteresis
- equal ranking -> stable engine_id tie-break

## Acceptance criteria
1. Production never automatically selects UNKNOWN/REJECTED engines.
2. Benchmark can explicitly select UNKNOWN but never silently enables it for production.
3. Device and quality hard gates run before ranking.
4. Measured reliability and conservative latency influence deterministic ranking.
5. Hysteresis prevents switching for marginal latency improvements.
6. Current engine is immediately abandoned when it becomes ineligible.
7. No prompt/image content enters selector inputs or decision records.
8. Existing AURA verification, telemetry, qualification, and full LOLA tests remain green.

## Deferred
Automatic LAN/remote fallback, semantic quality evaluator, thermal/battery policy, GPU/NPU scheduling, rejected-engine reset lifecycle, multi-engine ensembles, speculative parallel generation, and image/video engine co-scheduling.