# On-device skill learning — the app-layer P10 mirror (v1)

Status: implemented (PR pending; slice: "study and train deeper into lola")
Trigger: the ChatGPT-Brain infographic (2026-10-15) — its "LEARNING (Limited)"
panel ("I don't learn permanently from every chat") is the core model's honest
boundary. lola's answer to that boundary already exists in the cognitive stack
(P10 knowledge compiler + P11 learn-once/seal/reuse); this slice mirrors it to
the Android app layer so the on-device brain can TRAIN and REUSE skills.

## What lola had, mapped against the 7 lobes

| Infographic lobe | lola (on main, post-#206) | Status |
|---|---|---|
| 1. Perception | perception/identity/ (IdentityPerceptionEngine, HybridBackend, VectorMath) | present |
| 2. Reasoning Core | brain/BrainOrchestrator + BrainPlanner (deterministic LOCAL/HYBRID/EXTERNAL_FALLBACK) + HybridSynthesizer (P47 claim-level) | present |
| 3. Core Model | engine/GgufLocalEngine (on-device GGUF) + Minda Qwen3.8-27B cloud | present |
| 4. Memory | brain/ConversationMemory (bounded 12-turn) + cee/ (CognitiveStore/Blackboard) + Python P5-P15 | present, session-bounded |
| 5. Tool Agent | brain/LolaToolRegistry (local_answer, recall) + engine/ToolCallAgent + BrainToolAgent | present |
| 6. Safety & Guardrail | privacy/PrivacyClassifier + engine/ProviderState + BrainSynthesizer "never silently choose" + P6 immunity admission (Python) | present |
| 7. Personalization | cloud/ProviderFactory settings + data/ProviderConfigRepository | present, config-level |
| LEARNING (Limited) | **P10/P11 in Python only — NOT reachable from the app** | **the gap — this slice** |

## Design (P10 parity, app layer)

### brain/DeviceSkill.kt (new, pure JVM)
`SkillEpisode` / `DeviceSkill` / `DeviceSkillStep` / `DeviceSkillRunResult` +
`DeviceSkillCompiler.compile(episodes, domain)` and `.run(skill, domain,
observations)` — the P10 CandidateSkill mirror:
- common structure (success-constant keys) → discriminating conditions
  (success-constant keys that deviate in a failure) → unanimous recovery
  action → check/diagnose/recover steps;
- run: applied / condition_not_met / unobserved / incomplete /
  domain_mismatch — fail-closed INCOMPLETE below 2 successes or non-unanimous
  recovery (exact P10 fail-closed rules);
- documented divergences: String observation values (the on-device tool
  surface is JSON strings); no transfer_skill yet (next iteration).

### brain/SkillStore.kt (new, pure JVM)
On-device persistence in the app's private files dir (`episodes.json`,
`skills.json`): deterministic (sorted) serialization, idempotent replace,
controlled-empty on corrupt input (never a crash), File-injected for tests.

### brain/LolaToolRegistry.kt (extended)
Gains `learn_episode` / `compile_skill` / `run_skill` — registered ONLY behind
the new optional `skills: SkillStore? = null` param. With no store the
registry is EXACTLY the two pre-change tools (byte-identical `tools[]` — the
#206 gate stays green). `memory` gained a default so the pinned
`LolaToolRegistry(local, memory)` call shape survives; a 3-arg POSITIONAL
call is impossible to misuse because skills goes by name (memory is a
defaulted 3rd param — the same positional-binding trap class as the #207
merge).

### brain/BrainToolAgent.kt (extended)
Optional `skills: SkillStore? = null`; the no-store path keeps the pinned
`LolaToolRegistry(local, memory).build()` gate string, the store path uses
`LolaToolRegistry(local, memory = memory, skills = skills).build()`.

### runtime/LolaRuntimeController.kt (extended)
Optional `skills` param; the no-store path keeps the gate-pinned
`BrainToolAgent(cloud, local).answer(clean, token, onEvent)`; the store path
passes a fresh `ConversationMemory` + the store by name.

### MainActivity.kt (composition root)
`SkillStore(File(filesDir, "skills"))` → `LolaRuntimeController(localEngine,
skills = skillStore)`. The only place that owns the store (P40 dumb-host
invariant preserved: still no router, no direct registerProviders).

## Invariants held
- Reuse is inference-free: `run_skill` is a deterministic condition check —
  no GGUF, no cloud, no network (the P11 seal at the tool layer, falsified by
  `DeviceSkillTest.learn compile and run through the tools with no inference`
  asserting the fake engine was never queried).
- Privacy: competence lives in the app-private files dir; no provider ids,
  no credentials in the store.
- Backward-compat: no store ⇒ byte-identical two-tool registry; the #206 /
  #212 gates pass unchanged.

## Gate + registration
- `lola_android_device_skills.py` — 16 source checks (15 file checks + the
  JVM-test-presence check), stdlib, 0 model calls.
- `tests/test_lola_android_device_skills.py` — real tree + synthetic tree +
  4 falsification tests.
- `lola.py --android-device-skills-smoke` + `lola_stack_verify.py`
  (`android_device_skills` stage) + `toolchain-check.yml` (push/PR paths,
  py_compile, smoke step).
- Pinned-string relaxations (2, minimal): `LolaRuntimeController(localEngine)`
  → `LolaRuntimeController(localEngine` in provider-factory +
  runtime-controller gates (the composition-root invariant — still no router,
  still via the controller — is unchanged; only the optional skills arg was
  added).

## JVM tests (DeviceSkillTest, 10)
P10 parity (conditions/diagnosis/recovery, run reasons, <2-successes
fail-closed, non-unanimous recovery, unclassified outcomes ignored), store
round-trip determinism + corrupt-file controlled-empty + clear, tool surface
(2 tools without store, 5 with), learn→compile→run e2e with no-inference
assertion, validation/fail-closed tool paths.
