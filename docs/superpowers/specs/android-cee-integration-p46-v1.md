# P46 — Android CEE / LCF Runtime Integration (thread P19F) v1

**Phase:** P46 of the LOLA cognitive-runtime + Android cloud-injection track
(thread `6ac64b88`).
**Architecture:** `docs/superpowers/specs/android-cloud-provider-injection-v1.md` —
the **THIRD local pillar**: *"CEE → GGUF → cloud only if all local unavailable."*
**Branch:** `feat/cee-integration-p46` (base `main` @ `a0a013e`).
**Status:** BUILT, triple-registered, all local gates green, PR open.

---

## What this slice is

P40–P45 built the cloud-injection track: a runtime controller, secure
credentials, a provider factory, a state machine, an AUTO privacy classifier, and
lifecycle + cancellation. The architecture's local side was left with **two** tiers
only — a GGUF local engine and the cloud. The **CEE** (the deterministic, P17
"no-model" core: a logical knowledge store + blackboard + five operators) existed
only in Python (`lola_cee.py`, `lola_cognitive_store.py`,
`lola_cognitive_blackboard.py`) and was never wired into the Android runtime.

P46 closes that gap. It ports the CEE core to **pure-JVM Kotlin**, exposes it as a
`CeeEngine` that plugs into the existing `LocalEngine` contract, and wires it into
`LolaRuntimeController` as the **first local tier** — a pre-router fast path, so a
prompt the CEE can answer deterministically never touches GGUF or the cloud.

## Why this shape (scope decisions)

1. **Port the core, don't reinvent it.** The CEE's value is its *determinism* and
   its **fail-closed causal tracing** (the P17 "no guess" invariant). The Kotlin
   port is 1:1 with the Python operators — same `lookup`, `graphExpand`,
   `ruleExecute`, `constraintFilter`, `causalTraceUpstream`, same status set
   (`ROOT_CAUSE` / `CYCLE` / `AMBIGUOUS` / `DEPTH_LIMIT` / `UNKNOWN`). A Python
   mirror of the tracer is tested independently so the invariant is proven without
   depending on the Android build.

2. **Fail-closed applicability, not a model.** A `CeeEngine` answers a prompt
   **only when the prompt maps to validated store content** (`isApplicable`). It is
   READY iff the store is non-empty. A prompt it can't answer is *not* an error the
   router must swallow — the controller probes applicability first and simply does
   not route through it, so an inapplicable prompt falls through to GGUF/cloud
   **byte-for-byte unchanged**. No fabrication: the answer is a deterministic,
   evidence-cited summary of the matched entity's validated neighborhood, marked
   `DETERMINISTIC`, `needsRecheck = false`.

3. **Present-but-empty by default.** The controller takes `cee: CeeEngine? = null`.
   With no CEE injected the routing behavior is exactly the P40–P45 behavior — the
   same pattern as cloud injection (absent = no cloud). This is why the existing
   P40–P45 contract tests still pass untouched.

4. **First local tier = pre-router, LOCAL_ONLY only.** CEE is tried **before**
   `router.generate(` and only in `RoutingMode.LOCAL_ONLY` (network-DENY). That
   placement is deliberate: a sensitive prompt the CEE answers **never reaches a
   cloud provider**, so the P44 privacy invariant holds one tier earlier. It does
   not change AUTO behavior (cloud-fallback) — CEE is a local fast path, not a
   routing-policy change.

5. **Zero neural, zero network, zero Android** in the ported core. The whole
   `cee/` package has no `android.`, no `AI`, no `URL`. The gate checks that.

## Files

**New (main):**
- `cee/CognitiveStore.kt` — `Relation` (validated logical-knowledge edge) +
  `CognitiveStore` (entities, adjacency, `outgoing`/`incoming`, state validation,
  deterministic ordering). 1:1 with `lola_cognitive_store`.
- `cee/Blackboard.kt` — typed active workspace (known/unknowns/hypotheses/
  evidence/contradictions + `record` trace). 1:1 with `lola_cognitive_blackboard`.
- `cee/CeeOperators.kt` — the five deterministic operators; `causalTraceUpstream`
  fails closed on `CYCLE`/`AMBIGUOUS`/`DEPTH_LIMIT`, `ROOT_CAUSE` on an observed
  abnormal validated dependency. 1:1 with `lola_cee`.
- `cee/CeeEngine.kt` — `CeeEngine : LocalEngine` (`id = "local-cee"`),
  `isApplicable`/`matchEntity` (fail-closed), the causal trace's abnormal
  observations are the neighbors the PROMPT itself names (deterministic,
  prompt-grounded — the answer is fully determined by (store, prompt)),
  deterministic evidence-cited `generate`, respects the P45 `Cancellation` token;
  `CeeNotApplicable` for the fall-through.

**Changed (main):**
- `runtime/LolaRuntimeController.kt` — `cee: CeeEngine? = null` ctor param; a
  pre-router `LOCAL_ONLY` fast path that answers via the CEE when applicable
  (marks `DONE`/`local-cee`), else falls through to the router unchanged.

**New (test):**
- `cee/CeeEngineTest.kt` — 9 JVM falsification tests (zero AI, zero network):
  deterministic evidenced answer (byte-for-byte), fall-through on inapplicable,
  empty-store not-ready, sensitive-CEE-answers-never-reaches-cloud (cloud `posts
  == 0`), causal tracer `ROOT_CAUSE`, fail-closed `CYCLE`/`AMBIGUOUS`/`UNKNOWN`,
  no-CEE = P45 behavior unchanged.

**New (gates / tests / docs):**
- `lola_android_cee_integration.py` — source gate (stdlib, 0 model calls),
  `run_android_cee_integration_smoke()` → **30 checks**.
- `tests/test_lola_android_cee_integration.py` — runs the gate against the real
  tree + a Python mirror of the causal tracer proving the P17 fail-closed
  invariant (ROOT_CAUSE / UNKNOWN / AMBIGUOUS / CYCLE / DEPTH_LIMIT /
  non-validated-ignored / abnormal-on-path).
- `probe_p46_red.py` — RED probe (fails on a tree without the P46 wiring).

**Triple-registered:**
- `lola.py` — `--android-cee-integration-smoke` flag + handler.
- `.github/workflows/toolchain-check.yml` — both `on.push.paths` +
  `on.pull_request.paths`, the compile list, and a P46 smoke step.
- `lola_stack_verify.py` — `_MODULES` + `_cee_integration_ok()` + results dict.

## Proof (local, on `feat/cee-integration-p46`)

- Python suite: **1481 passed, 21 skipped** (1473 → +8).
- Stack-verify: **66 modules** (65 → +1), **0 missing, 0 failed stages**.
- P46 gate: **30/30**, 0 model calls.
- `probe_p46_red.py`: GREEN.
- `lola.py --android-cee-integration-smoke`: exit 0.
- All P40–P44 + P45 gates still green (regression: no CEE = unchanged behavior).
- Causal-tracer Python mirror: 7/7 (the P17 "no guess" invariant proven
  independently of the Android build).

## CI log

- **Round 1** (head `9213039`, PR #182): build FAIL — `CeeEngineTest >
  applicable_prompt_returns_deterministic_evidenced_answer` at CeeEngineTest.kt:73
  (`assertTrue(r1.text.contains("root-cause: breaker"))`). Cause: the engine's
  causal trace ran with `abnormal = emptyMap()`, so nothing was ever observed
  abnormal → the trace returned `UNKNOWN` and no `root-cause:` line was emitted.
  Fix (head `6d22dd5`): the trace's abnormal observations are now the **neighbors
  the prompt itself names** (`observedAbnormal` — `power` + "check breaker" →
  `breaker` abnormal → `ROOT_CAUSE: breaker`). Deterministic, prompt-grounded, no
  model, no randomness; a neighbor not named in the prompt stays normal (the
  `no-CEE-unchanged` / fall-through tests still pass).
- **Round 2 (FINAL GREEN)** (head `6d22dd5458f59759833e44524fc40072f54d8cf9`):
  build PASS (compile + full unit-test suite, 139 tests incl. the 9 CEE tests),
  runtime-smoke (emulator) PASS, Bot Health PASS, Python verification PASS,
  Toolchain PASS (P46 smoke step). PR #182 MERGEABLE / CLEAN.

## Honest caveats

- The **applicability matcher** is deliberately conservative (entity id substring
  or all long words of an entity's `function`). It is a *locality* heuristic, not a
  semantic model — it can under-match (→ fall through to GGUF, which is safe) but
  is built to never *over*-match and fabricate. A richer matcher (embeddings, a
  small intent classifier) is a follow-on, out of scope for this deterministic
  slice.
- The CEE is wired for `LOCAL_ONLY`. In `AUTO` mode the CEE is currently a pure
  fast path the router does not consult; extending AUTO to prefer a CEE answer for
  a matched entity is a follow-on once the matcher is proven on real store data.
- The emulator `runtime-smoke` job is a known infra-flaky job (adb teardown / boot
  timeout) — independent of this code.
