# LOLA Unified Cognitive Runtime V2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the Hermes-parity scaffolding with one persistent, resource-governed, evidence-first LOLA runtime that powers Android Work Chat and exposes truthful capability status.

**Architecture:** A CognitiveRouter escalates from cache/FTS to reasoning, tools, research and bounded TaskGraph work. Every capability executes through a central CapabilityRouter and enforced ResourceGovernor, while SQLite/FTS supplies persistent cold state and bounded caches supply the hot working set. Existing H1–H13 modules migrate behind V2 contracts and remain rollback-safe until equivalent behavior is verified.

**Tech Stack:** Existing Python LOLA core and tests; Python stdlib `sqlite3`, `asyncio`, `hashlib`, `ipaddress`, `socket`; existing Android project/runtime and platform APIs discovered during implementation; provider-specific adapters behind ConnectorBus only.

**Spec:** `docs/superpowers/specs/2026-10-04-lola-unified-cognitive-runtime-v2-design.md`

## Global Constraints

- One authority path: CapabilityRouter -> capability/policy check -> ResourceGovernor -> execution -> Evidence Bus.
- Fast path precedes inference; inference precedes external research; delegation is last escalation.
- SQLite/FTS is canonical persistent cold state; RAM caches are bounded and evictable.
- Imported workspaces are metadata-first and never blindly loaded into RAM/model context.
- `COOL_CPU` changes workload only; no root/CPU-frequency manipulation or busy-wait cooling.
- Network retrieval fails closed on unsafe/unresolved destinations and revalidates redirects.
- Workspace/web/provider/UI/model content is untrusted data and cannot expand permissions.
- Capability status is derived from actual backend availability and verification; interface-only capability cannot be GREEN.
- Existing H1–H13 code is migrated incrementally and removed only after V2 behavioral equivalence.
- `main` is not modified by implementation tasks.

## Review Focus

1. Process death during an active Work task must restore a consistent session/checkpoint without replaying a committed side effect — Tasks 1, 6 and 14 test it.
2. File changes during indexing must not publish mixed old/new FTS evidence — Tasks 2 and 3 test transactional generation switching.
3. DNS/redirect changes between validation and connection must not reach private/local targets — Task 8 tests transport-bound destination validation.
4. Thermal/memory pressure while agents/browser/media are active must enforce the new budget rather than merely report it — Tasks 5, 7, 9 and 12 test live degradation/cancellation.
5. Rotation/backgrounding while a tool waits for approval must preserve the request exactly once and must not auto-approve it — Tasks 13 and 14 test UI/runtime restoration.

---

### Task 1: V2 Persistent Store and Migrations

**Files:**
- Create: `lola_v2_store.py`
- Create: `tests/test_v2_store.py`

**Interfaces:**
- Produces: `V2Store(path)`, `V2Store.transaction()`, `V2Store.migrate()`, versioned tables for workspaces/files/chunks/FTS, sessions/messages/checkpoints, evidence, memory, tasks, artifacts, capability cache and scheduler.

- [ ] Write failing tests for schema creation, migration idempotence, transaction rollback, process reopen persistence, version-conflict rejection and FTS availability/fallback behavior.
- [ ] Run `python -m pytest tests/test_v2_store.py -v`; verify RED.
- [ ] Implement the minimal SQLite store with WAL where supported, foreign keys, migration versioning and explicit transactions.
- [ ] Run the test file; verify GREEN including reopen-after-close.
- [ ] Commit `feat: add v2 persistent store`.

### Task 2: Incremental Workspace Registry

**Files:**
- Create: `lola_v2_workspace.py`
- Create: `tests/test_v2_workspace.py`

**Interfaces:**
- Consumes: `V2Store`.
- Produces: `WorkspaceRegistry.import_source(...)`, `scan_delta(...)`, `stream_digest(path, chunk_bytes)`, generation/version metadata.

- [ ] Write failing tests proving initial metadata scan does not read full contents, unchanged reopen performs no digest/parser work, changed/new files stream digests, deleted files invalidate records, and interrupted scans never expose a mixed generation.
- [ ] Verify RED.
- [ ] Implement metadata-first delta scan and bounded streaming SHA-256 with transactional generation switch.
- [ ] Verify GREEN using a large-file fixture that detects whole-file reads.
- [ ] Commit `feat: add incremental workspace registry`.

### Task 3: FTS Retrieval and Evidence Packs

**Files:**
- Create: `lola_v2_retrieval.py`
- Create: `tests/test_v2_retrieval.py`

**Interfaces:**
- Consumes: `V2Store`, workspace generations.
- Produces: `EvidenceRef`, `EvidencePack`, `WorkspaceRetriever.retrieve(query, limit, byte_budget)`.

- [ ] Write failing tests for bounded FTS results, source/range/digest provenance, changed-file invalidation, deterministic ordering, byte budget and contiguous source expansion.
- [ ] Verify RED.
- [ ] Implement chunk indexing/retrieval with FTS-first search and bounded original-file expansion.
- [ ] Verify GREEN and assert retrieval does not materialize the entire workspace.
- [ ] Commit `feat: add bounded evidence retrieval`.

### Task 4: Capability Registry, Lazy Loader and Truthful States

**Files:**
- Create: `lola_v2_capabilities.py`
- Create: `tests/test_v2_capabilities.py`

**Interfaces:**
- Produces: `CapabilityState`, `CapabilitySpec`, `CapabilityRegistry.register/probe/load/unload/status`, loader/unloader hooks and toolsets.

- [ ] Write failing tests for `ABSENT -> CONTRACT_ONLY -> AVAILABLE -> READY -> RUNNING -> VERIFIED/FAILED`, runtime availability probes, lazy load, pressure unload and interface-only never-green.
- [ ] Verify RED.
- [ ] Implement registry/state machine without importing heavy backends during registry construction.
- [ ] Verify GREEN and measure that a fake heavy loader is untouched before first use.
- [ ] Commit `feat: add lazy capability registry`.

### Task 5: Enforced ResourceGovernor / COOL_CPU

**Files:**
- Create: `lola_v2_resource_governor.py`
- Create: `tests/test_v2_resource_governor.py`

**Interfaces:**
- Produces: `ResourceSnapshot`, `TaskCost`, `ExecutionBudget`, `ResourceDecision`, `ResourceGovernor.evaluate(...)` and budget-update subscription/cancellation signal.

- [ ] Write failing tests for normal, warm, hot, severe, critical and recovery hysteresis; battery saver; low/critical RAM; privacy-forbidden offload; idle zero-work; and live budget reduction during an active task.
- [ ] Verify RED.
- [ ] Implement deterministic policy and budget propagation; no direct CPU clock controls.
- [ ] Verify GREEN including no hot/cool oscillation under alternating boundary samples.
- [ ] Commit `feat: enforce v2 mobile resource budgets`.

### Task 6: WorkSession, Checkpoints and Persistent Memory

**Files:**
- Create: `lola_v2_session.py`
- Create: `lola_v2_memory.py`
- Create: `tests/test_v2_session_memory.py`

**Interfaces:**
- Consumes: `V2Store`.
- Produces: `WorkSession`, `SessionStore`, `Checkpoint`, `MemoryStore`, session lineage/search and HOT/WARM/COLD memory access.

- [ ] Write failing tests for create/resume, process reopen, branch lineage, scoped capability/privacy policy, compact checkpoint, FTS session search, bounded warm cache and meaningful-episode consolidation.
- [ ] Verify RED.
- [ ] Implement persistent sessions/memory with bounded LRU warm cache and version checks.
- [ ] Verify GREEN and assert cold history does not remain resident in the warm cache.
- [ ] Commit `feat: add persistent work sessions and memory`.

### Task 7: CapabilityRouter and CognitiveRouter

**Files:**
- Create: `lola_v2_router.py`
- Create: `tests/test_v2_router.py`

**Interfaces:**
- Consumes: `CapabilityRegistry`, `ResourceGovernor`, `WorkspaceRetriever`, `WorkSession`.
- Produces: `CapabilityRequest/Result`, `CapabilityRouter.execute(...)`, `CognitiveRoute`, `CognitiveRouter.route(...)`.

- [ ] Write failing tests proving cache/FTS precedes inference, inference precedes external research, delegation is last escalation, permission denial precedes loading, governor can queue/degrade/offload/stop, early evidence sufficiency stops escalation, and every executed result enters the evidence path.
- [ ] Verify RED.
- [ ] Implement routers and safe activity reason codes such as `cache_miss`, `freshness_required`, `multi_step_required` without hidden reasoning payloads.
- [ ] Verify GREEN with fake capabilities that record load/execution order and live budget changes.
- [ ] Commit `feat: add unified cognitive capability routing`.

### Task 8: Hardened WebGateway and BrowserManager

**Files:**
- Create: `lola_v2_web.py`
- Create: `lola_v2_browser.py`
- Create: `tests/test_v2_web_browser.py`

**Interfaces:**
- Consumes: CapabilityRouter budget/cancellation policy.
- Produces: validated `WebRequest/WebEvidence`, transport contract bound to validated destination, `BrowserManager` bounded sessions.

- [ ] Write failing tests for HTTPS policy, private/loopback/link-local/metadata/reserved blocking, DNS failure fail-closed, redirect re-resolution/revalidation, redirect count/bytes/MIME/decompression/time limits, malicious page instructions as data, session expiry and pressure close.
- [ ] Verify RED with fake resolver/transport/browser; include a DNS-rebinding fixture where validation and connection addresses differ.
- [ ] Implement destination-bound retrieval and BrowserManager lifecycle without embedding browser dependencies in the cognitive core.
- [ ] Verify GREEN.
- [ ] Commit `feat: harden web and browser execution`.

### Task 9: Process Runtime and Bounded TaskGraph

**Files:**
- Create: `lola_v2_process.py`
- Create: `lola_v2_tasks.py`
- Create: `tests/test_v2_process_tasks.py`

**Interfaces:**
- Consumes: `ExecutionBudget`, WorkSession capabilities.
- Produces: `ProcessRegistry`, streaming `ProcessEvent`, `TaskGraph`, `TaskNode`, bounded `AgentPool`.

- [ ] Write failing tests for allowlist/capability denial, stable process IDs, stdout/stderr streaming, timeout/cancel cleanup, task dependencies, no recursive unbounded delegation, budget-reduced concurrency, checkpoint and terminal audit state.
- [ ] Verify RED.
- [ ] Implement process abstraction and bounded task executor; Android/remote backends remain adapters.
- [ ] Verify GREEN with fake processes/agents and forced single-worker budget.
- [ ] Commit `feat: add bounded process and task runtime`.

### Task 10: Artifacts and Conflict-Safe Mutations

**Files:**
- Create: `lola_v2_artifacts.py`
- Create: `tests/test_v2_artifacts.py`

**Interfaces:**
- Consumes: `V2Store`, WorkSession, EvidenceRefs.
- Produces: staged `create/read/diff/preview/update/commit/rollback`, versioned `Artifact`.

- [ ] Write failing tests for staged mutation, stale version conflict, cancellation before commit, provenance retention, rollback and explicit authority for destructive/external mutation.
- [ ] Verify RED.
- [ ] Implement transactional artifact versions and preview-before-commit path.
- [ ] Verify GREEN.
- [ ] Commit `feat: add versioned v2 artifacts`.

### Task 11: MCP, Connectors, Providers and Scheduler

**Files:**
- Create: `lola_v2_connectors.py`
- Create: `lola_v2_scheduler.py`
- Create: `tests/test_v2_connectors_scheduler.py`

**Interfaces:**
- Consumes: `V2Store`, CapabilityRegistry/Router.
- Produces: `ConnectorBus`, lazy MCP schema cache/discovery, provider capability discovery, persistent `Scheduler`.

- [ ] Write failing tests for lazy MCP startup, bounded discovery concurrency, schema cache invalidation, unsupported verb rejection, credential redaction, provider absence non-green, persistent schedule reopen, no recursive schedule creation and fresh scoped WorkSession per run.
- [ ] Verify RED.
- [ ] Implement normalized connector contracts, persistent cache/scheduler and adapter seams; do not hard-code provider credentials.
- [ ] Verify GREEN with fake MCP/provider adapters and restart simulation.
- [ ] Commit `feat: add lazy connectors and persistent scheduler`.

### Task 12: Aura Media and Device/Desktop Bridges

**Files:**
- Create: `lola_v2_media.py`
- Create: `lola_v2_device.py`
- Create: `tests/test_v2_media_device.py`

**Interfaces:**
- Consumes: CapabilityRouter and ExecutionBudget.
- Produces: lazy Aura provider routing for vision/STT/TTS/image/video; separate observe/action DeviceBridge/DesktopBridge contracts.

- [ ] Write failing tests for lazy provider load, provider missing status, thermal queue/offload, observe-vs-act permissions, high-impact action approval, budget cancellation and untrusted UI text unable to expand authority.
- [ ] Verify RED.
- [ ] Implement provider/device routing and platform-neutral contracts; no unrestricted shell/OS control.
- [ ] Verify GREEN with fake adapters.
- [ ] Commit `feat: add governed aura and device bridges`.

### Task 13: Android Work Chat V2 Integration

**Files:**
- Modify: exact Android Work Chat/view-model/service/bridge files discovered from the existing Android tree during execution; record paths before editing.
- Create: Android tests beside the repository's established Android test layout.

**Interfaces:**
- Consumes: WorkSession, CognitiveRouter, activity/evidence streams, ResourceGovernor state.
- Produces: actual active-workspace chat, Sources/Activity/Browser/Preview surfaces, AUTO portrait/landscape reflow and permission/approval UI.

- [ ] Map the existing Android UI/runtime bridge and fail the task rather than inventing parallel Kotlin/Compose files if the required source is absent.
- [ ] Add failing tests for folder -> active workspace -> chat evidence, portrait/landscape/portrait state preservation, keyboard/small-screen layout, active cancellation, resource mode display, and rotation/background while approval is pending without duplicate/automatic approval.
- [ ] Implement the smallest integration following the existing Android UI architecture and priority order: Chat/Send/Stop -> workspace/task -> Sources -> Activity -> resource/online -> secondary controls.
- [ ] Run available Android unit/instrumentation tests; record environment-limited tests explicitly rather than marking them green.
- [ ] Commit `feat: connect Android Work Chat to unified runtime`.

### Task 14: Migration, End-to-End Verification and Truthful Parity Matrix

**Files:**
- Create: `lola_v2_runtime.py`
- Create: `lola_v2_verification.py`
- Create: `tests/test_v2_end_to_end.py`
- Modify: old H1–H13 wrappers only to delegate/deprecate after equivalent V2 behavior exists.

**Interfaces:**
- Consumes: complete V2 stack.
- Produces: composition root, executable verification checks and capability matrix derived from real probe/test outcomes.

- [ ] Write end-to-end tests for local workspace question/evidence, unchanged reopen fast path, changed-file incremental invalidation, local+web research, process-death resume, denied side effect, cancellation, thermal/RAM checkpoint/degrade, connector absence, and approval restoration exactly once.
- [ ] Verify RED before composition/migration.
- [ ] Implement `UnifiedRuntime` composition so all capability execution crosses CapabilityRouter/ResourceGovernor/Evidence path; adapt useful H1–H13 modules only behind these contracts.
- [ ] Run all V2 tests and existing LOLA cognitive/full-chain/stack verification commands documented by the repository; fix regressions rather than accepting build-only success.
- [ ] Run repository-wide available tests/builds and Android tests; capture exact environment limitations.
- [ ] Produce parity matrix where GREEN only means `VERIFIED`; YELLOW means available/ready but external/platform verification remains; RED means absent/failed/security regression/backend missing.
- [ ] Compare against the V2 spec for uncovered requirements, secrets, accidental binary/plan deletions and unintended changes.
- [ ] Commit `test: verify unified cognitive runtime v2`.

## Completion Gate

Complete means the V2 composition root is used by Android Work Chat; SQLite/FTS persistence survives restart; workspace indexing is incremental and bounded; web redirect/DNS protections are tested; ResourceGovernor budgets are actually obeyed by executors; agents/process/browser/media are cancellable and pressure-aware; provider-dependent features report truthful status; AUTO orientation preserves state; existing LOLA cognitive behavior has no known regression; and representative Android measurements for latency, peak/sustained RAM, CPU load, thermal transitions and post-task idle activity are recorded where the environment permits measurement.

Do not merge to `main` as part of this plan unless separately requested.