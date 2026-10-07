# P13 — Internet Live Knowledge (S4 "Internet teacher" + section 9 boundary)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P13 —
internet live knowledge", S4 "Internet teacher", §9 "Internet changes role",
§22 "Internet callback follows the same principle", §23 "Fallback results
must return through the fuse".

## The contract (S4, verbatim pipeline)

```text
LOLA KNOWLEDGE GAP
        |
   SOURCE ROUTER
        |
        +-- Official documentation / Primary source / Research
        |   / Trusted secondary / General web / AI
        v
   RETRIEVE -> ISOLATE -> CLAIM EXTRACTION -> REVALIDATE -> ACTIVE WORKSPACE
```

with the hard boundary (section 9):

```text
INTERNET -> UNTRUSTED DATA -> VALIDATION -> ACTIVE -> COMPILED
Never: Internet -> trusted .LCF directly.
```

## What P13 is (and is not)

The internet becomes **external live memory** — a retrieval source the
cognition can consult through a **precise-target callback** (section 22:
state the gap, preferred source class, version constraint, required fields —
not "search the internet about X"). P13 is the S4 pipeline with the
revalidation delegated to the P6 immune admission gate + epistemic fuse, and
internet access governed by the P11 IntelligenceGate 'internet' channel.

It does **not** do real HTTP: the network is a caller-provided seam
`fetch(endpoint, request) -> RawDocument | None`, so the entire trust
pipeline is testable offline and deterministic.

## What it adds — `lola_live_knowledge.py`

* **`SourceRegistry` / `route()`** — the SOURCE ROUTER: preferred source
  class first, then trust rank (`official_doc < primary_source < research <
  trusted_secondary < general_web < ai`), then name. Deterministic.
* **`LiveKnowledgeRequest`** — the section-22 callback: topic, **scope**
  (bound to P6 scope binding), preferred class, version constraint,
  required fields, min revision epoch, fetch budget.
* **`RawDocument` / `ExtractedClaim`** — the UNTRUSTED side: a document has
  a source class, version, revision epoch; CLAIM EXTRACTION yields claims
  with cited evidence and the required fields present.
* **`run_pipeline()`** — RETRIEVE (each fetch COUNTED on the P11 'internet'
  channel) -> ISOLATE (class mismatch -> quarantined) -> hard filters
  (VERSION_MISMATCH / REVISION_STALE -> quarantined) -> per-claim
  MISSING_REQUIRED_FIELDS -> **REVALIDATE through P6 `admit_external_claim`
  + epistemic fuse** -> VALIDATED_KNOWLEDGE (trusted classes only) /
  HYPOTHESIS (weak classes are never verified by construction) / QUARANTINED.
  Stops after the first validated document; budget-bounded; routing traced.
* **The boundary, stated as fact**: the pipeline returns candidate
  knowledge (`lcf_written_directly: False` always) — only a downstream,
  gated commit may persist to LCF.

## Trust model

* Trusted classes (may produce VALIDATED): `official_doc`, `research`,
  `primary_source`.
* Hypothesis-only (never verified by construction): `general_web`, `ai`,
  `trusted_secondary` — their claims pass through P6 as UNVERIFIED and
  surface as HYPOTHESIS, which a downstream learner may treat as training
  material, not truth.
* One fetched document = one independent evidence ROOT for P6 lineage
  (in-document citations are provenance, not independent origins).

## Smoke battery (`run_live_knowledge_smoke()`, 9 checks, all green)

| check | meaning |
|---|---|
| trusted_doc_validated_not_direct_write | official v6.2 -> VALIDATED, 1 counted fetch, LCF untouched |
| weak_sources_hypotheses_only | web+AI docs -> HYPOTHESIS, never validated |
| version_mismatch_quarantined | v5.9 doc when '6' required -> QUARANTINED |
| revision_stale_quarantined | revision below min epoch -> QUARANTINED |
| sealed_gate_no_internet | P11 gate sealed -> 0 fetches, GATE_SEALED |
| router_preferred_then_trust_rank | routing order deterministic |
| missing_required_field_quarantined | claim lacking required fields -> QUARANTINED |
| deterministic | identical report across runs |
| fetch_budget_respected | empty endpoints don't consume budget; network_calls == fetches |

## Verification

- RED probe `probe_p13_red.py`: 7 gaps before -> **0 after** (all behavioral).
- `tests/test_lola_live_knowledge.py`: **15 passed** (request contract,
  registry, router ordering, all quarantine reasons, sealed gate, counting,
  stop-on-first-validation, trace determinism, smoke).
- Full suite: **1293 passed** (was 1278 before P13).
- `python lola.py --live-knowledge-smoke` -> `passed: true`.
- `--stack-verify` green (`live_knowledge` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only; the only "network" is the caller's seam; trust
  rules are pure logic.

## Where it lands

Branch `feat/lcf-live-knowledge-p13` stacked on `feat/lcf-decisive-experiment`
(#143), which is stacked on #142 — keeping the lcf track linear:
**#142 (P12) -> #143 (north-star) -> this PR (P13)**. Merge bottom-up as the
session did with the earlier stack; merge = Fatah's call.
