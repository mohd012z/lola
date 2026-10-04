# LOLA Development Status

> Mobile-friendly verification dashboard. This file reports evidence status, not feature marketing.

## Status legend

- 🟢 **GREEN / VERIFIED** — implemented + tests passed + behavior verified + regression checked.
- 🟡 **ISOLATED / PENDING** — intentionally isolated, experimental, or environment/provider verification pending.
- 🔴 **RED / NOT VERIFIED** — incomplete, failed, or not yet behaviorally verified.

## V3 consolidated milestones

| Milestone | R scope | Purpose | Status |
|---|---|---|---|
| M1 State | R1 + R12 foundation | Durable WorkSession, operation journal, recovery/lifecycle foundation | 🔴 RED |
| M2 Capability | R2 + R3 | Canonical CapabilityRegistry/Broker + existing LOLA adapters | 🔴 RED |
| M3 Workspace | R4 | Incremental workspace, SQLite/FTS retrieval, EvidencePack | 🔴 RED |
| M4 Chat Intelligence | R5 + R6 | Structured answers, inline PreviewBlock, ActiveReferent | 🔴 RED |
| M5 Mobile | R7 + R12 | Chat / Work / More, responsive Android lifecycle/UI | 🔴 RED |
| M6 Performance | R8 + lightweight R9 | ResourceBroker, thermal/RAM budgets, progressive tools | 🔴 RED |
| M7 Online | R10 | Hardened web/browser and online research adapters | 🔴 RED |
| M8 Verification | R13 | End-to-end behavior, security, regression and performance proof | 🔴 RED |
| Experimental Agents | R11 | TaskGraph, multi-agent, scheduler/MCP expansion | 🟡 ISOLATED |

## Current focus — M1 / R1

**Branch:** `repair/lola-v3-r1-isolated`

### Implemented in code
- Durable SQLite/WAL V3 store foundation.
- Persistent canonical WorkSession model.
- Optimistic WorkSession version conflict protection.
- Checkpoints and pending-approval persistence fields.
- Sequential transactional schema migrations.
- Operation journal with PLANNED → AUTHORIZED → RUNNING → COMMITTED transitions and FAILED/CANCELLED terminal handling.
- SQLite busy/lock classification and bounded busy timeout.
- Persisted JSON corruption detection.
- Database quick health check.

### Still required before M1 can turn GREEN
- Execute the R1 test suite successfully.
- Add/execute migration failure injection.
- Add/execute lock-contention tests.
- Add/execute malformed-state recovery tests.
- Prove committed operations are not replayed after restart.
- Prove pending approvals remain pending after restart.
- Prove workspace generation publication is atomic.
- Run existing LOLA regression tests.
- Validate Android/process-restoration behavior where the environment permits.

**M1 status: 🔴 RED — code exists, verification incomplete.**

## Architecture rule

`WorkSession → IntentRouter → CapabilityBroker → ResourceBroker → capability → EvidenceBus → validation → AnswerComposer → Chat`

Preview is part of the originating Chat answer. Work owns workspace context. More exposes specialist/legacy LOLA functions.

## Deletion/isolation policy

Do not delete existing useful LOLA functionality while V3 is under construction. Old paths may be retired only after adapter/native V3 behavior demonstrates equivalent behavior and passes regression verification. R11 autonomous/multi-agent expansion remains isolated until M1–M8 are stable.

## Update rule

A milestone may change to 🟢 only when its required implementation exists, its tests pass, its behavior is verified, regressions are checked, and remaining unknowns are explicitly disclosed. Build success or interface presence alone is not GREEN.
