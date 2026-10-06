# P12 — Mobile Optimization (a performance layer over proven cognition)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 22.

## The contract (section 22, verbatim)

```text
Only after cognition is proven:
    SQLite optimize
    integer IDs
    packed graphs
    hot skill cache
    mmap
    incremental reasoning
    binary LCF
    cognitive bytecode
Do not reverse this order.
```

**Order check:** P11 (the cognition proof) is merged on main (#140, `1ebdeb3`
contains it) BEFORE P12. Order preserved, not reversed.

## What P12 is (and is not)

P12 is a **performance/storage layer** over the P0–P11 cognitive stack. It
makes proven competence cheap to hold and run on a phone. It **never changes
what a skill reasons** — it stores, packs, caches, and serves. If the P11
proof holds, P12 must hold too: the same conditions, the same diagnoses, the
same recovery — just faster and smaller.

## What it adds — `lola_mobile_opt.py`

### SQLite optimize + integer IDs — `MobileStore`
Phone-tuned pragmas: `journal_mode=WAL` (concurrent read while the phone
writes, no full-lock), `synchronous=NORMAL` (safe under WAL, much faster than
FULL), `mmap_size=4MiB` (zero-copy read path for hot pages), `cache_size=-2000`
(~2MB page cache), `temp_store=MEMORY`. Skills are keyed by **INTEGER rowid**
(autoincrement primary key) — a single indexed integer op per lookup — with the
name as a UNIQUE secondary index (upsert-by-name stays O(log n), primary key
stays the cheap integer).

### binary LCF / packed graphs — `pack_graph` / `unpack_graph`
A labeled directed graph (a skill's causal topology: condition nodes + edges)
packs into a small binary blob: `LCPK | ver | n | m | nodes | edges | crc32`.
Typed values (bool/int/float/str) so the round-trip is lossless for a skill's
condition set. Deterministic (no timestamps, no dict order). `unpack_graph`
raises `ValueError` on any corruption — magic, version, length, CRC, or
trailing bytes.

### hot skill cache — `HotSkillCache`
Bounded **LRU** memoization of compiled skills (the expensive artifact on a
phone). Capacity ≥ 1, deterministic eviction (least-recently-used), recency
refreshes on hit. A pure caching layer — it changes only how often the compile
function runs, never what it returns.

### incremental reasoning — `IncrementalReasoner` + `fingerprint_query`
A reasoning query is fingerprinted (order-invariant: known/unknown sets are
sorted, canonical JSON → SHA-256) so a repeat of the *same logical question*
arriving in any field order is a cache hit with **zero re-reasoning**; a
different question still calls the reasoner. The reasoner is a seam (no model
here) — pure incremental caching of an already-proven cognition step.

### cognitive bytecode — `compile_skill_bytecode`
A P10 CandidateSkill step list (check → diagnose → recover) compiles to a
versioned `LBCO` bytecode program (ops `CHECK`/`DIAGNOSE`/`RECOVER`/`HALT`,
length-prefixed operands). A mobile runtime can execute it without re-parsing
the JSON step list every time. Pure encoding of already-proven steps.

## Smoke battery (`run_mobile_opt_smoke()`, 5 checks, all green)

| check | meaning |
|---|---|
| sqlite_wal_integer_ids | WAL + NORMAL active; integer IDs; upsert same name → same id, payload updated |
| binary_lcf_pack_roundtrip_checksum | lossless round-trip; a single corrupted byte → ValueError |
| hot_skill_cache_lru | bounded LRU: hits don't recompile, evicted key recompiles, size ≤ capacity |
| incremental_reasoning | same logical query (any field order) = 1 reason call; different query reasons again |
| cognitive_bytecode | P10 steps compile to an inspectable, deterministic program |

## Verification

- RED probe `probe_p12_red.py`: 3 gaps before (no mobile store, no packed
  graph, no cache/reasoner) → **0 after** (all behavioral).
- `tests/test_lola_mobile_opt.py`: **16 passed** (store pragmas/IDs/upsert,
  pack round-trip + byte-level corruption, LRU eviction/recency, incremental
  fingerprint invariance, bytecode, smoke).
- Full suite: **1263 passed, 16 subtests passed** (was 1247 before P12).
- `python lola.py --mobile-opt-smoke` → `passed: true`.
- `--stack-verify` green (mobile_opt stage). Triple-registered: `lola.py`
  flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke step),
  `lola_stack_verify.py` (_MODULES, stage, results dict).
- Sovereign: stdlib-only (sqlite3/struct/zlib/hashlib), zero model calls.

## Built against main

Branch off main after #140 (P11) merged. File-isolated from the session's
Android work (`app/`) — no overlap, so it can land clean whenever.

## Deferred

P12 completes the "prove then optimize" arc. Remaining thread items past P12
(P13+) and the Android-side P1–P10 v2-chat line (the session's own numbering,
#131–#141) are separate tracks.
