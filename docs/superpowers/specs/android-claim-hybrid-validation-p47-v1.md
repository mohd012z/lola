# P47 — Android Claim-Level Hybrid Validation (thread P19G) v1

**Phase:** P47 of the LOLA cognitive-runtime + Android cloud-injection track
(thread `6ac64b88`).
**Architecture:** `docs/superpowers/specs/android-cloud-provider-injection-v1.md` —
deferred item: *"P19G claim-level hybrid validation (P10 upgrade)."*
**Branch:** `feat/claim-hybrid-validation-p47` (base `main` @ `d2e71c3`).
**Status:** BUILT, triple-registered, all local gates green, PR open.

---

## What this slice is

P10 (PR #141) replaced the old HYBRID *concatenation* with **validated
synthesis**: the router asks local (source of truth) + one ready external
(advisory), and `HybridSynthesizer` compares them as **whole texts** —
normalized-equal → `AGREEMENT`, otherwise `CONTRADICTION` that surfaces both
full answers and quarantines for recheck.

The thread's follow-up note (§4016/§4239) flagged the remaining boundary:
> *current `HYBRID` still compares whole answers. P10 should replace that with
> proper evidence comparison, contradiction handling, and a single
> LOLA-synthesized answer.*

P47 makes that comparison **claim-level** — the "P10 upgrade" the architecture
defers to P19G. It is a pure, deterministic upgrade to
`engine/HybridSynthesizer.kt`:

## Design

### Claim extraction (`splitClaims`)
Deterministic, order-preserving, zero AI:
1. newlines → `. `;
2. split on sentence punctuation (`.` `!` `?`);
3. **split compound sentences on coordinating conjunctions** (`and` / `or`) that
   join two complete clauses — *"The relay is healthy and the breaker is
   tripped"* is **two** claims, not one;
4. lowercase + trim each claim.

### Claim matching (`matches`)
Strict, fail-closed, no fuzzy guessing:
- exact / containment on normalized text (an external claim verified when its
  normalized text contains, or is contained in, a local claim); **plus**
- a strict **≥90% token-overlap** fallback (only for claims with ≥4 content
  tokens) so reworded multi-token claims verify (`"the breaker is tripped"`
  matches `"the relay is healthy and the breaker is tripped"` — 4/4 = 100%),
  while a 3-token contradiction does **not** (`"the relay is healthy"` vs
  `"the relay is faulty"` = 67% < 90% — a contradiction is not an agreement).

### Synthesis (the upgrade)
- Whole-text equal → `AGREEMENT` (unchanged from P10).
- Single-claim on each side → **P10 text preserved byte-for-byte**
  (`"LOLA found conflicting provider outputs and will not silently choose one.\n\nLocal (…)…"`)
  — the P10 contract its tests pin down is untouched.
- Multi-claim → **claim-level verification**:
  - every external claim verified AND every local claim covered by an external
    claim → `AGREEMENT` (a claim-level agreement — wording may differ from
    whole-text equality), returns the local text, `needsRecheck = false`, dual
    provenance.
  - otherwise → **`CONTRADICTION_PARTIAL`** (new state): `needsRecheck = true`,
    and the synthesized answer lists, with each claim's source:
    * `Verified by both (local + cloud):` — the agreeing claims;
    * `Disputed — external-only (cloud):` — external claims no local claim
      verifies;
    * `Unverified — local-only (local):` — local claims no external claim
      covers.
    It **does not** dump both full answers when most claims agree.
- Per-claim provenance: `HybridSynthesis` now carries `localClaims`,
  `externalClaims`, and `verifications: List<ClaimVerification>`
  (`externalClaim` → `verifiedBy: String?`).

### Invariant preserved + strengthened
The P10 **"never silently choose"** rule is the load-bearing behavior and is
kept: a contradiction (whole or partial) still quarantines (`needsRecheck =
true`) and names every disputed claim with its source — it just stops surfacing
*both full answers* when most claims actually agree. The chat bridge's
`quarantined` flag now covers `CONTRADICTION_PARTIAL` as well as
`CONTRADICTION`.

### Integration
`IntelligenceRouter` is **untouched** — it already takes the synthesizer via the
P10 ctor param (`hybridSynthesizer: HybridSynthesizer = HybridSynthesizer()`), so
the upgrade drops in with no router change. The HYBRID `GenerateResult` still
surfaces `evidenceState` / `provenance` / `needsRecheck` as before.

## Files

**Changed (main):**
- `engine/HybridSynthesizer.kt` — `CONTRADICTION_PARTIAL` state,
  `ClaimVerification`, claim fields on `HybridSynthesis`, `splitClaims`
  (incl. conjunction split), `matches` (containment + ≥90% token overlap), and
  the claim-level synthesis path (P10 text preserved on the legacy path).
- `engine/IntelligenceRouter.kt` — doc note only (the HYBRID clause now points at
  the claim-level synthesizer).
- `chat/LolaChatBridge.kt` — `quarantined` covers `CONTRADICTION_PARTIAL`.

**New (test):**
- `engine/HybridSynthesizerTest.kt` — 9 JVM falsification tests (zero AI, zero
  network): deterministic extraction, containment + overlap matching, claim-level
  agreement (wording differs, dual provenance, no recheck), whole-text agreement,
  partial contradiction (quarantined, names disputed + unverified claims with
  source, per-claim provenance, NOT the whole-answer dump), P10 single-claim text
  preserved byte-for-byte, and the router surfacing the claim-level state.

**New (gates / tests / docs):**
- `lola_android_claim_hybrid_validation.py` — source gate (stdlib, 0 model calls),
  `run_android_claim_hybrid_validation_smoke()` → **17 checks**.
- `tests/test_lola_android_claim_hybrid_validation.py` — runs the gate + a Python
  mirror of `splitClaims`/`matches` proving the ≥90% threshold and conjunction
  split.
- `probe_p47_red.py` — RED probe.

**Triple-registered:**
- `lola.py` — `--android-claim-hybrid-validation-smoke` flag + handler.
- `.github/workflows/toolchain-check.yml` — both `on.push.paths` +
  `on.pull_request.paths`, the compile list, and a P47 smoke step.
- `lola_stack_verify.py` — `_MODULES` + `_claim_hybrid_validation_ok()` + results
  dict.

## Proof (local, on `feat/claim-hybrid-validation-p47`)

- Python suite: **1487 passed, 21 skipped** (1481 → +6).
- Stack-verify: **67 modules** (66 → +1), **0 missing, 0 failed stages**.
- P47 gate: **17/17**, 0 model calls.
- `probe_p47_red.py`: GREEN.
- `lola.py --android-claim-hybrid-validation-smoke`: exit 0.
- All P40–P46 gates still green; the 5 P10 router tests in
  `IntelligenceRouterTest` still pass unchanged (P10 contract preserved).
- Claim-matching Python mirror: 6/6 (threshold + conjunction split proven
  independently of the Android build).

## CI log

- **Round 1 (FINAL GREEN)** (head `8585bf952544939de4144c215e6ff369661da903`,
  PR #183): build PASS (compile + full unit-test suite, incl. the 9 new
  HybridSynthesizer tests and the 5 P10 router tests unchanged), runtime-smoke
  (emulator) PASS, Bot Health PASS, Python verification PASS, Toolchain PASS
  (P47 smoke step), validate PASS. PR #183 MERGEABLE / CLEAN — all checks pass
  on the first round (no real fixes needed).

## Honest caveats

- Claim extraction is a **syntactic** decomposition (sentences + conjunctions),
  not semantic parsing. It handles the app's short diagnostic/answer style well;
  long compound-complex prose can over-split or miss a claim (both fail toward
  "more disputed" — never toward silent agreement, which is the safe direction).
  A semantic claim parser is a follow-on, out of scope for this deterministic
  slice.
- The ≥90% token-overlap threshold is a **strict** heuristic: it only ever
  *verifies* a reworded claim (moves a case from CONTRADICTION toward AGREEMENT)
  and is deliberately conservative (≥4 tokens required) so it cannot turn a real
  contradiction into a silent agreement.
- The CEE (P46) is a LOCAL tier, not a HYBRID adviser, so P19G does not change
  its wiring — CEE still runs pre-router in `LOCAL_ONLY` only.
