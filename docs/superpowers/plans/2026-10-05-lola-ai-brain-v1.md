# LOLA AI Brain v1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a local-first LOLA cognitive runtime that generates task proposals, performs only scoped actions, verifies observed results, and learns only from governed evidence.

**Architecture:** Reuse the existing LOLA gateway, KIP envelopes, cognition ladder, evidence bus, episode and memory modules. Add a strict provider/proposal boundary and a capability executor; keep model output advisory until typed evidence verifies a claim. Preserve the deterministic S0 path and treat Android GGUF as a provider adapter, using open PR #120 rather than duplicating its files.

**Tech Stack:** Python 3, standard library for the deterministic core, pytest for Python tests; Kotlin, Android Gradle, JNI and C++ for the Android GGUF adapter.

**Spec:** `docs/superpowers/specs/ai-brain-v1-design.md`

## Global Constraints

- No model, user or tool can assert its own output as verified.
- Capability availability does not grant execution authority.
- Unknown actors, trust mismatches, missing scopes and invalid evidence fail closed.
- Remote output remains inference until checked against evidence.
- Every task has bounded model calls, time, memory and action count, with a stop reason.
- Secrets are excluded from prompts, logs, durable episodes and benchmark fixtures.
- Local-first behavior is observable; external routing is disclosed.
- Each provider call and tool call records model/tool identity and outcome.

## Review Focus

1. **Untrusted `external_hits` or model output:** cannot become observation-grade evidence without a validated record bound to the claim. Test in Task 1.
2. **Duplicate citations or sources sharing one origin:** cannot count as independent corroboration. Test in Task 1.
3. **Unavailable provider or malformed model response:** retain deterministic S0 behavior and report degraded capability. Test in Task 2.
4. **Denied, timed-out, partial or failed tool action:** cannot produce an executed/verified success state. Test in Task 3.
5. **Prompt-injected source/tool output and stale, superseded memory:** remain untrusted, cannot trigger actions or promotion, and stay blocked after restart. Test in Tasks 3, 4 and 6.

---

## File map

| Path | Responsibility |
|---|---|
| `lola_cognitive_evidence.py` | Typed evidence records, provenance validation and claim-bound verification. |
| `lola_cognitive_entry.py` | Carry typed evidence through the gateway/loop/fuse; keep source labels as unverified candidates. |
| `lola_model_provider.py` | Provider-neutral request/result contract and deterministic fake-provider seam. |
| `lola_model_tiers.py` | Resolve registered capability tiers to callable adapters rather than metadata-only names. |
| `lola_cognitive_loop.py` | Build a structured answer/action proposal with provider identity; never self-verify a model answer. |
| `lola_capability_executor.py` | Enforce exact scope, execute registered actions, and emit execution/observation records. |
| `lola_cognitive_episode.py`, `lola_cognitive_learning.py`, `lola_memory_retrieval.py` | Reuse existing episode, candidate and lifecycle code; add only the missing orchestration seam. |
| `android/app/src/main/cpp/*`, `android/app/src/main/java/com/msa/lola/engine/*` | Android local GGUF inference adapter. Continue/review the existing PR #120 work; do not create parallel JNI/engine files. |
| `tests/test_cognitive_evidence_contract.py` | Evidence trust and binding tests. |
| `tests/test_model_provider.py` | Provider registry, malformed output and S0 fallback tests. |
| `tests/test_capability_executor.py` | Permission and action lifecycle tests. |
| `tests/test_brain_memory_integration.py` | Episode replay, blocked retrieval and promotion tests. |
| `tests/test_brain_full_chain.py` | End-to-end deterministic and fake-provider tests. |

## Interfaces

- Evidence: `EvidenceRecord(evidence_id: str, claim_id: str, source_kind: EvidenceKind, source: str, locator: str, content_digest: str, validated: bool, task_id: str)`.
- Claim verification: `verify_claim(claim_id: str, records: Sequence[EvidenceRecord]) -> FuseVerdict`. Only validated `DIRECT_OBSERVATION` or `TEST_RESULT` records bound to the exact claim may satisfy verification.
- Provider: `ModelProvider.generate(request: ModelRequest) -> ModelResponse`. The response carries `provider_id`, `model_id`, `local`, `text`, and status; it is always a proposal.
- Action lifecycle: `ActionProposal -> AuthorizationResult -> ActionResult -> ObservationRecord -> VerificationResult`. Each transition is a separate record; a missing result is never success.
- Memory: use the existing `Episode`, `LessonCandidate` and `retrieve_knowledge` contracts; only verified, provenance-carrying episodes can produce candidates.

## Task 1: Make evidence claim-bound and typed

**Files:**
- Modify: `lola_cognitive_evidence.py`
- Modify: `lola_cognitive_entry.py`
- Modify: `lola_epistemic_fuse.py`
- Test: `tests/test_cognitive_evidence_contract.py`
- Test: `tests/test_cognitive_entry.py`

**Interfaces:**
- Produces `EvidenceKind`, `EvidenceRecord` and `verify_claim(claim_id, records)`.
- Existing `external_hits: Sequence[str]` remains accepted for compatibility but is advisory input only; it cannot be passed as observation evidence.

- [ ] Write failing tests for model output, user claims, source labels, invalid records, duplicate source origins, wrong claim binding, valid direct observations, valid test results, and contradictions.
- [ ] Run `python -m pytest tests/test_cognitive_evidence_contract.py tests/test_cognitive_entry.py -q`; confirm the source-label-as-observation case fails.
- [ ] Implement immutable typed evidence records and claim-bound verification in `lola_cognitive_evidence.py`.
- [ ] Change `cognitive_entry` to accept validated records separately from `external_hits`; make the fuse consume verified claim verdicts rather than promoting every cited ID.
- [ ] Run the focused tests and `python lola.py --full-chain-smoke`; expect all checks green and the source-label-only case CUT.
- [ ] Commit as `fix: require validated evidence for cognitive verification`.

## Task 2: Connect the cognition ladder to a real provider contract

**Files:**
- Create: `lola_model_provider.py`
- Modify: `lola_model_tiers.py`
- Modify: `lola_cognitive_loop.py`
- Test: `tests/test_model_provider.py`
- Test: `tests/test_runtime_loop.py`

**Interfaces:**
- `ModelRequest(task_id, prompt, context, max_tokens, timeout_seconds)`.
- `ModelResponse(provider_id, model_id, local, text, status)`.
- `ProviderRegistry.register(level, provider)` and `ProviderRegistry.resolve(level, budget, network_available)`.
- A provider result may propose an answer or plan but cannot create evidence, execute tools or set `verified=True`.

- [ ] Write failing tests for registered local provider selection, absent tier, network-disabled remote provider, exhausted budget, timeout and malformed/empty output.
- [ ] Run `python -m pytest tests/test_model_provider.py -q`; confirm RED.
- [ ] Implement the provider protocol and registry adapter seam; preserve the existing deterministic L0–L4 behavior when no model is registered.
- [ ] Add provider identity and advisory status to the cognitive loop report; do not change claim confidence from model text.
- [ ] Run `python -m pytest tests/test_model_provider.py tests/test_runtime_loop.py -q` and `python lola.py --cognitive-loop-smoke`.
- [ ] Commit as `feat: connect cognition ladder to model providers`.

## Task 3: Add bounded action execution and observation

**Files:**
- Create: `lola_capability_executor.py`
- Modify: `lola_interaction_gateway.py`
- Modify: `lola_cognitive_entry.py`
- Test: `tests/test_capability_executor.py`
- Test: `tests/test_cognitive_entry.py`

**Interfaces:**
- `ActionProposal(task_id, capability, scope, arguments, expected_delta, side_effect_class)`.
- `authorize_action(proposal, actor, registry) -> AuthorizationResult`.
- `execute_action(proposal, authorization, adapters) -> ActionResult`.
- `observe_result(action_result) -> ObservationRecord`.

- [ ] Write failing tests for unknown actor, wrong scope, unavailable capability, read-only success, timeout, exception, partial result, and an adapter claiming success without an observation.
- [ ] Run `python -m pytest tests/test_capability_executor.py -q`; confirm RED.
- [ ] Implement default-deny capability resolution and distinct proposed/authorized/executed/observed/verified states. v1 registers only deterministic read-only test adapters.
- [ ] Connect the cognitive entry to return proposals; execute only when the caller explicitly requests execution and the gateway authorizes the exact scope.
- [ ] Run `python -m pytest tests/test_capability_executor.py tests/test_cognitive_entry.py -q`; confirm every failed or missing observation stays unverified.
- [ ] Commit as `feat: add scoped cognitive action executor`.

## Task 4: Connect episodes to governed memory retrieval

**Files:**
- Modify: `lola_cognitive_episode.py`
- Modify: `lola_cognitive_learning.py`
- Modify: `lola_memory_retrieval.py`
- Modify: `lola_cognitive_fabric.py` only if the existing EventStore needs a narrow typed-event adapter.
- Test: `tests/test_brain_memory_integration.py`
- Test: `tests/test_cognitive_learning.py`
- Test: `tests/test_memory_retrieval.py`

**Interfaces:**
- `record_episode(events, verification_results) -> Episode`.
- `candidate_from_episode(episode) -> LessonCandidate | None` remains the candidate boundary.
- `retrieve_task_memory(records, task_context) -> Sequence[RetrievalResult]` returns only usable lifecycle versions with provenance.

- [ ] Write failing tests for process restart/replay, duplicate event IDs, superseded knowledge, contradictory episodes, failed regression, and successful verified candidate creation.
- [ ] Run `python -m pytest tests/test_brain_memory_integration.py -q`; confirm RED.
- [ ] Wire verified action/evidence events into the existing episode projection; do not create a second event store.
- [ ] Connect lifecycle-aware retrieval to task context; blocked or expired knowledge must be returned as unavailable with a reason, never silently substituted.
- [ ] Add promotion checks for transfer and regression evidence while keeping candidates reversible.
- [ ] Run focused memory/learning tests and commit as `feat: connect verified episodes to governed memory`.

## Task 5: Complete Android local GGUF provider without duplicating PR #120

**Files:**
- Review and continue: existing branch `feat/android-local-inference` / PR #120.
- Existing PR files include: `android/app/src/main/cpp/lola_llama_jni.cpp`, `GgufNativeBridge.kt`, `JniGgufNativeBridge.kt`, `GgufLocalEngine.kt`, `ConversationMemory.kt`, and their tests.
- Modify only where review or tests show a gap.
- Test: existing `GgufLocalEngineTest.kt`, `ConversationMemoryTest.kt`, Android build workflow.

**Interfaces:**
- Implement existing `LocalEngine.loadModel(path)`, `health()`, `generate(request)` and `unload()` contracts.
- UI must disclose model identity, local/external route and unavailable state.

- [ ] Review PR #120 diff for actual native model load/generation, ABI/library provenance, JNI error propagation, cancellation and resource cleanup; do not copy its files into the brain branch.
- [ ] Add failing Kotlin tests for invalid/corrupt model, unload during generation, native error, cancellation and local-only behavior.
- [ ] Run `./gradlew :app:testDebugUnitTest`; confirm RED for the uncovered cases.
- [ ] Complete only the missing JNI/provider behavior; never report ready when native inference is not linked.
- [ ] Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` and the Android arm64 runtime/model-load smoke on a supported device or documented emulator.
- [ ] Integrate the verified provider adapter without merging unrelated PR changes; record model/runtime/device identities.

## Task 6: Add full-chain brain tests and reconcile layer terminology

**Files:**
- Modify: `NEW_LOLA.md`
- Modify: `COGNITIVE_FABRIC.md`
- Modify: `lola_cognitive_loop_smoke.py` or add `lola_brain_smoke.py`
- Create: `tests/test_brain_full_chain.py`
- Modify: `.github/workflows/*` only if a required check is missing.

**Interfaces:**
- Preserve `CapabilityLevel` for the existing L0–L8 capability ladder.
- Define `CognitiveLayer` for the L1–L5 perception/state/reasoning/abstraction/governance architecture; do not use one level label for both concepts.

- [ ] Write failing full-chain tests for deterministic no-model completion, model-proposed answer pending verification, prompt-injected source/tool text treated as data, authorized read-only action, denied action, evidence mismatch/recheck and governed memory promotion/rejection.
- [ ] Run `python -m pytest tests/test_brain_full_chain.py -q`; confirm RED.
- [ ] Implement only the minimal integration and layer naming clarification needed for the tests to exercise the actual gateway-to-memory path.
- [ ] Run `python -m pytest tests/test_brain_full_chain.py tests/test_cognitive_entry.py tests/test_cognitive_evidence_contract.py tests/test_capability_executor.py tests/test_brain_memory_integration.py -q`.
- [ ] Run `python lola.py --full-chain-smoke`, `python lola.py --stack-verify`, and full `python -m pytest tests -q`.
- [ ] Confirm Android unit tests/build from Task 5 are green; report Python and Android evidence separately.
- [ ] Commit as `test: verify LOLA AI brain full cognitive cycle`.

## Task 7: Benchmark and completion gate

**Files:**
- Create: `fixtures/ai_brain_v1_benchmark.example.json`
- Create: `docs/superpowers/specs/ai-brain-v1-evaluation.md`
- Modify: `lola_tiny_beast_benchmark.py` only if an existing metric cannot represent a required acceptance measure.
- Test: `tests/test_brain_benchmark.py`

- [ ] Write failing benchmark schema tests for fixed model/build/hardware identities, unseen transfer, independent evidence, false-solved outcomes and regression outcomes.
- [ ] Run `python -m pytest tests/test_brain_benchmark.py -q`; confirm RED.
- [ ] Implement a benchmark fixture and report separate task success, false-verified rate, regression rate, provider/tool calls, latency, memory and device resource measurements.
- [ ] Run synthetic harness tests and confirm the output explicitly says empirical improvement is not proven.
- [ ] Run measured baseline and learned trials on the same model/build and hardware; only claim system-intelligence gain if every spec gate passes.
- [ ] Commit as `test: add measured LOLA brain evaluation gate`.

## Completion gates

Do not call the AI brain complete until:

- Evidence-integrity tests prove untrusted/model output cannot self-verify.
- A provider generates usable proposals and the S0 path remains available.
- Tool execution is separately authorized, observed and verified.
- Memory retrieval and promotion respect lifecycle, transfer and regression rules.
- Full Python suite, full-chain smoke, stack verification, Android unit tests and APK build pass.
- Real local inference has runtime evidence; an APK build alone is insufficient.
- Measured behavior and remaining limitations are reported separately from synthetic tests.
