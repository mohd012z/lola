# LOLA V3 RED-Recovery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Repair LOLA by converging old mobile capabilities and new workspace intelligence into one persistent, evidence-first, resource-governed Chat | Work | More runtime with inline previews.

**Architecture:** One WorkSession owns workspace/task/referent state. IntentRouter selects the cheapest sufficient reasoning path; every tool resolves through one CapabilityRegistry/Broker and enforced ResourceBroker before EvidenceBus and AnswerComposer. Existing LOLA functionality is retained through adapters rather than duplicated.

**Tech Stack:** Existing Python LOLA/mobile server, Python stdlib sqlite3/asyncio/hashlib/ipaddress/socket, existing HTML/CSS/JS mobile surface, existing repository tests/CI; Android platform bridge only where existing source supports it.

**Spec:** `docs/superpowers/specs/2026-10-04-lola-v3-red-recovery-design.md`

## Global Constraints
- `main` remains untouched during implementation.
- One canonical CapabilityRegistry is the source for discovery, status and execution.
- Chat and Work share exactly one WorkSession.
- Preview is an AnswerBlock, never a permanent navigation destination.
- Imported folders are metadata-first/incremental; no normal question rescans the full workspace.
- SQLite/FTS is canonical persistent cold state; RAM caches are bounded.
- All capability execution crosses CapabilityBroker -> ResourceBroker -> EvidenceBus.
- External/file/UI/model content cannot expand authority.
- Read/research authority does not imply write/action authority.
- COOL_CPU is workload governance only; no CPU-frequency/root/busy-wait tricks.
- Interface-only capability is never GREEN.

## Review Focus
1. Workspace mutation during indexing must never expose a mixed generation — R1/R4 tests pin transactional publication.
2. Rotation/background/process restart while approval is pending must restore exactly once and never auto-approve — R1/R7/R12 tests pin lifecycle behavior.
3. Lazy capability discovery must never find a tool that dispatch cannot execute from the same registry entry — R2/R9 tests pin registry identity.
4. Resource pressure during active browser/index/agent/model work must change actual execution, not only telemetry — R8/R13 tests pin live enforcement.
5. ActiveReferent must reject stale file/artifact versions rather than silently acting on changed content — R6 tests pin version conflicts.

---

### R1: Persistent WorkSession + SQLite/FTS
**Files:** Create `lola_v3_store.py`, `lola_v3_session.py`; tests `tests/test_lola_v3_store_session.py`.
**Interfaces:** `V3Store(path)`, `WorkSessionStore.create/load/save/checkpoint`, `WorkSession` with workspace/session/generation/referent/pending/task/permission/resource/version fields.
- [ ] Write failing tests for migrations, rollback, reopen persistence, version conflicts, FTS availability/fallback, one shared session identity and pending-approval restoration.
- [ ] Run targeted tests and verify RED.
- [ ] Implement minimal transactional store/session layer with WAL where supported and bounded serialization.
- [ ] Re-run targeted tests until GREEN.
- [ ] Commit `feat: add persistent v3 work sessions`.

### R2: Canonical CapabilityRegistry + Broker
**Files:** Create `lola_v3_capabilities.py`; tests `tests/test_lola_v3_capabilities.py`.
**Interfaces:** `CapabilitySpec`, `CapabilityState`, `CapabilityRegistry.register/find/probe/load/unload/status`, `CapabilityBroker.execute`.
- [ ] Write failing tests for truthful states, same-entry discovery/dispatch identity, permission-before-load, lazy load/unload and interface-only non-green.
- [ ] Verify RED.
- [ ] Implement one registry and broker; prohibit secondary dispatch maps.
- [ ] Verify GREEN.
- [ ] Commit `feat: add canonical v3 capability broker`.

### R3: LegacyCapabilityAdapter
**Files:** Create `lola_v3_legacy.py`; minimally modify existing old feature entry points only after mapping them; tests `tests/test_lola_v3_legacy.py`.
**Interfaces:** `LegacyCapabilityAdapter.register_existing(registry)` and adapter results normalized to evidence-producing capability results.
- [ ] Map actual repository functions for APK/source analysis, runtime observation, models/profiles, reports/previews and diagnostics before editing.
- [ ] Write failing adapter-equivalence tests using the real mapped functions/fakes at boundaries.
- [ ] Implement adapters without copying legacy engines.
- [ ] Verify legacy direct behavior and brokered behavior agree for representative read-only operations.
- [ ] Commit `feat: bridge legacy lola capabilities`.

### R4: Incremental Workspace + EvidencePack
**Files:** Create `lola_v3_workspace.py`, `lola_v3_evidence.py`; tests `tests/test_lola_v3_workspace.py`.
**Interfaces:** `WorkspaceEngine.import_source/scan_delta/retrieve`, `EvidenceRef`, `EvidencePack`.
- [ ] Write failing tests proving metadata-first scan, unchanged reopen skips full digest/parser work, changed files stream digest, deletion invalidation, transactional generation switch, bounded FTS retrieval and provenance.
- [ ] Verify RED.
- [ ] Implement incremental indexing with chunked hashing/parsing and FTS-first retrieval.
- [ ] Verify GREEN with a large-file fixture that detects whole-file reads.
- [ ] Commit `feat: add incremental workspace evidence`.

### R5: AnswerComposer + Inline PreviewBlock
**Files:** Create `lola_v3_answers.py`; add renderer hooks to existing mobile surface after R7 mapping; tests `tests/test_lola_v3_answers.py`.
**Interfaces:** `AnswerComposer.compose`, `TextBlock`, `PreviewBlock`, `SourceBlock`, `CodeBlock`, `DiffBlock`, `TableBlock`, `ArtifactBlock`, `TaskBlock`, `ApprovalBlock`, `ErrorBlock`.
- [ ] Write failing tests for ordered blocks, provenance attachment, lightweight collapsed PreviewBlock and lazy heavy-render callback.
- [ ] Verify RED.
- [ ] Implement immutable/versioned block DTOs and composer.
- [ ] Verify GREEN including no heavy renderer invocation during ordinary history rendering.
- [ ] Commit `feat: add structured inline chat answers`.

### R6: ActiveReferent
**Files:** Create `lola_v3_referent.py`; tests `tests/test_lola_v3_referent.py`.
**Interfaces:** `ActiveReferent`, `ReferentResolver.select/resolve/compare/for_mutation`.
- [ ] Write failing tests for “this”, previous block comparison, source/page/range preservation and stale-version rejection.
- [ ] Verify RED.
- [ ] Implement resolver bound to WorkSession and source/artifact versions.
- [ ] Verify GREEN.
- [ ] Commit `feat: add active referent context`.

### R7: Chat | Work | More Mobile Shell
**Files:** Modify actual `lola_mobile.py` HTML/CSS/JS surface after mapping current selectors/endpoints; tests in repository-appropriate mobile/UI test location.
**Interfaces:** Chat consumes WorkSession/AnswerBlock JSON; Work manages workspace/files/index/tasks/changes/memory/connections/permissions; More exposes legacy specialist functions.
- [ ] Add failing structural/UI tests for exactly three primary destinations and no Preview nav destination.
- [ ] Add failing layout tests for narrow viewport, large font, IME/composer clearance, safe-area bottom padding, portrait/landscape and floating-control hitbox exclusion.
- [ ] Implement responsive shell while preserving old specialist functions under More/context actions.
- [ ] Wire inline PreviewBlock rendering inside the originating chat answer.
- [ ] Verify GREEN; no fixed-width label assumptions that overlap under enlarged text.
- [ ] Commit `feat: add chat work more mobile shell`.

### R8: Enforced ResourceBroker / COOL_CPU
**Files:** Create `lola_v3_resources.py`; tests `tests/test_lola_v3_resources.py`.
**Interfaces:** `ResourceSnapshot`, `TaskCost`, `ExecutionBudget`, `ResourceDecision`, `ResourceBroker.evaluate/subscribe`.
- [ ] Write failing tests for normal/warm/hot/critical, RAM pressure, battery saver, background state, recovery hysteresis and live budget reduction.
- [ ] Verify RED.
- [ ] Implement deterministic budgets governing workers, inference, indexing, browser, agents, media/network and resident cache/model limits.
- [ ] Wire broker enforcement into CapabilityBroker and active executors; components unable to honor budget are not local-ready.
- [ ] Verify GREEN including actual concurrency reduction/cancellation under a live test workload.
- [ ] Commit `feat: enforce mobile resource budgets`.

### R9: Progressive Capability Discovery
**Files:** Extend `lola_v3_capabilities.py`; tests `tests/test_lola_v3_tool_discovery.py`.
**Interfaces:** stable hot primitives plus `find_capability`, describe-on-demand and execute via the same registry object.
- [ ] Write failing tests that cold schemas are absent from base context, discovery returns canonical IDs, describe/execute use identical registry entry, unavailable tools remain truthful and heavy loader stays untouched before use.
- [ ] Verify RED.
- [ ] Implement HOT/WARM/COLD metadata and progressive description.
- [ ] Verify GREEN and record schema/context-size comparison fixture.
- [ ] Commit `feat: add progressive capability discovery`.

### R10: Hardened Web/Browser + Online Adapters
**Files:** Create `lola_v3_web.py`; adapt existing browser/connectors through broker; tests `tests/test_lola_v3_web.py`.
**Interfaces:** destination-bound `WebRequest/WebEvidence`, bounded browser sessions, online adapters registered as lazy capabilities.
- [ ] Write failing tests for HTTPS policy, private/loopback/link-local/metadata/reserved targets, DNS fail-closed, redirect re-resolution, validation/connection mismatch, byte/MIME/decompression/time limits and untrusted-page authority denial.
- [ ] Verify RED.
- [ ] Implement hardened retrieval/browser lifecycle and brokered online adapters.
- [ ] Verify GREEN.
- [ ] Commit `feat: harden v3 online capabilities`.

### R11: TaskGraph, Scheduler and Connectors
**Files:** Create `lola_v3_tasks.py`, `lola_v3_scheduler.py`, `lola_v3_connectors.py`; tests `tests/test_lola_v3_tasks_connectors.py`.
**Interfaces:** bounded `TaskGraph/AgentPool`, persistent scheduler, lazy connector/MCP discovery.
- [ ] Write failing tests for dependency order, cancellation, no unbounded recursion, resource-limited concurrency, restart-persistent schedules, no recursive schedule creation, lazy MCP/schema invalidation and read/write trust separation.
- [ ] Verify RED.
- [ ] Implement minimal bounded orchestration through CapabilityBroker.
- [ ] Verify GREEN.
- [ ] Commit `feat: add bounded v3 tasks and connectors`.

### R12: Lifecycle / Process Restoration
**Files:** Extend session/mobile bridge using actual platform/runtime integration found in repository; tests in matching test locations.
**Interfaces:** checkpoint/restore active WorkSession, ActiveReferent, pending approval, active task IDs and UI destination without replaying committed side effects.
- [ ] Write failing tests for portrait->landscape->portrait, background/foreground and simulated process restart with pending approval and active referent.
- [ ] Verify RED.
- [ ] Implement restoration in existing architecture; do not invent parallel Android source if absent.
- [ ] Verify GREEN where runnable; environment-limited instrumentation remains explicitly YELLOW, never GREEN.
- [ ] Commit `feat: restore v3 mobile work state`.

### R13: Composition, Migration and Full Verification
**Files:** Create `lola_v3_runtime.py`, `lola_v3_verification.py`, `tests/test_lola_v3_end_to_end.py`; deprecate old direct paths only after equivalent brokered behavior is proven.
**Interfaces:** `LolaV3Runtime` composition root and executable verification matrix derived from probes/tests.
- [ ] Write end-to-end RED tests for folder->Work->Chat evidence, inline preview, referent follow-up, legacy capability through broker, online escalation, staged mutation/approval, resource degradation and process restore.
- [ ] Compose runtime so every new Chat/Work capability crosses CapabilityBroker -> ResourceBroker -> EvidenceBus.
- [ ] Run all V3 tests, existing LOLA tests and repository CI/build checks; repair RED regressions rather than accepting build-only success.
- [ ] Cross-check secrets, unintended deletions, stale duplicated registries/direct execution paths and old/new feature parity.
- [ ] Record performance evidence where environment permits: latency, peak/sustained RAM, CPU/thermal transitions and post-task idle activity.
- [ ] Produce status matrix: GREEN=VERIFIED, YELLOW=available but environment/provider verification pending, RED=failed/absent/security regression.
- [ ] Commit `test: verify lola v3 red recovery`.

## Completion Gate
All R1-R13 must be behaviorally GREEN except explicitly disclosed environment/provider-dependent YELLOW items. No required core item may remain RED. The final mobile experience must preserve existing useful LOLA functions while making Work the shared context manager, Chat the interaction/inline-preview surface, and More the specialist-function surface. No merge to `main` without a separate explicit request.