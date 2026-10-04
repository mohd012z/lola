# LOLA Work/Desktop M0–M9 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build resource-aware Work Chat, workspace retrieval, safe tools/web/browser/artifacts/connectors/desktop control, and shared sessions while preserving LOLA's sovereign cognitive/evidence path.

**Architecture:** M0 supervises resource consumption across M1–M9. All user/tool paths retain Interaction Gateway/KIP provenance and evidence/recheck/governor boundaries; tools expose typed capability-scoped contracts rather than becoming alternate brains.

**Tech Stack:** Existing Python/stdlib LOLA core and tests; existing Android project/runtime; Android platform APIs for battery/thermal/memory/background signals; provider-specific adapters only behind M7.

**Spec:** `docs/superpowers/specs/2026-10-04-lola-work-desktop-m0-m9-design.md`

## Global Constraints

- Preserve default-deny, novelty-before-external, evidence-first, and sovereign/offline paths.
- Imported folders are references by default; never inject an entire workspace into model context/RAM.
- Android idle has no inference, folder/browser polling, or unnecessary network activity.
- M0 may `RUN`, `DEGRADE`, `QUEUE`, `OFFLOAD`, `CHECKPOINT`, or `STOP`; M1–M9 cannot override it.
- No direct CPU-frequency manipulation/root dependency.
- External/destructive actions require exact scoped capability and approval policy.
- Credentials are never hard-coded in APK/repository source.

## Review Focus

1. Android critical-memory/thermal transition during active inference must checkpoint or stop safely, not corrupt a WorkSession — Task 1 tests it.
2. Workspace source changes during retrieval must invalidate only affected evidence/index records — Task 3 tests it.
3. Malicious webpage/source instructions must remain untrusted data and cannot grant tool capabilities — Tasks 5/6 test it.
4. Cancellation/timeout during side-effecting tools must leave an auditable terminal state and staged writes safe — Tasks 4/7 test it.
5. Concurrent/offline edits from Android/Desktop/CLI must surface conflicts instead of silent last-writer-wins — Task 10 tests it.

---

### Task 1: M0 Resource Governor

**Files:**
- Create: `lola_resource_governor.py`
- Create: `tests/test_resource_governor.py`
- Modify: Android bridge/runtime entry only where existing lifecycle/resource callbacks are already centralized.

**Interfaces:**
- Produces: `ResourceSnapshot`, `TaskCost`, `ResourceDecision`, `ResourceGovernor.evaluate(snapshot, cost, policy) -> ResourceDecision`.
- Decision enum: `RUN|DEGRADE|QUEUE|OFFLOAD|CHECKPOINT|STOP`.

- [ ] Write failing tests for ADAPTIVE normal run, battery saver degradation, critical memory checkpoint/stop, thermal degradation, privacy-forbidden offload, and idle zero-work policy.
- [ ] Run `python -m pytest tests/test_resource_governor.py -v`; verify RED.
- [ ] Implement minimal immutable policy/data types and deterministic `evaluate` logic; Android bridge maps platform signals to `ResourceSnapshot` without controlling CPU clocks.
- [ ] Run the test file; verify GREEN and deterministic repeated decisions.
- [ ] Commit `feat: add Android resource governor`.

### Task 2: M1 WorkSession

**Files:**
- Create: `lola_work_session.py`
- Create: `tests/test_work_session.py`
- Modify: cognitive entry/gateway integration at the narrow session handoff.

**Interfaces:**
- Consumes: M0 resource mode/decision.
- Produces: `WorkSession`, `WorkspaceSourceRef`, `SessionStore.create/load/checkpoint`, carrying session/workspace/provenance/capability/version fields.

- [ ] Write failing tests for create/resume, provenance preservation, scoped permissions, compact checkpoint, invalid/mismatched workspace rejection.
- [ ] Run tests and verify RED.
- [ ] Implement session model/store and gateway binding without weakening KIP/default-deny.
- [ ] Run WorkSession tests plus existing interaction-gateway tests; verify GREEN.
- [ ] Commit `feat: add scoped work sessions`.

### Task 3: M2 Workspace Registry/Retrieval

**Files:**
- Create: `lola_workspace.py`
- Create: `lola_workspace_retrieval.py`
- Create: `tests/test_workspace.py`

**Interfaces:**
- Consumes: `WorkSession`, source references, M0 budgets.
- Produces: `SourceRecord`, `EvidenceRecord`, `WorkspaceRegistry.scan_delta(...)`, `WorkspaceRetriever.retrieve(query, budget) -> list[EvidenceRecord]`.

- [ ] Write failing tests for metadata-first import, changed-file-only invalidation, deleted file, bounded retrieval, evidence source/range/digest, and no whole-folder RAM/context materialization.
- [ ] Verify RED.
- [ ] Implement registry fingerprints, parser routing seam, incremental invalidation and bounded retrieval.
- [ ] Verify workspace tests GREEN under forced single-worker/resource-degraded mode.
- [ ] Commit `feat: add incremental workspace retrieval`.

### Task 4: M3 Tool Router + Activity Stream

**Files:**
- Create: `lola_tool_router.py`
- Create: `lola_tool_activity.py`
- Create: `tests/test_tool_router.py`

**Interfaces:**
- Consumes: WorkSession capabilities, `TaskCost`, M0 decision.
- Produces: `ToolSpec`, `ToolRequest`, `ToolResult`, `ActivityEvent`, `ToolRouter.execute(...)`.

- [ ] Write failing tests for denied capability, resource queue/degrade, timeout, cancellation, side-effect classification, terminal audit event and no hidden-reasoning payload.
- [ ] Verify RED.
- [ ] Implement typed registry/router/activity stream; all calls bind actor/session/workspace/tool scope.
- [ ] Run router plus gateway/fuse tests; verify GREEN.
- [ ] Commit `feat: add governed tool router`.

### Task 5: M4 WebGateway

**Files:**
- Create: `lola_web_gateway.py`
- Create: `tests/test_web_gateway.py`

**Interfaces:**
- Consumes: ToolRouter, M0 network budget.
- Produces: validated `WebRequest`, `WebEvidence`; provider-neutral `search` and HTTPS `fetch` seams.

- [ ] Write failing tests for HTTPS validation, private/local target rejection, redirect/size/MIME/time limits, provenance, prompt-injection text treated as data, and resource cancellation.
- [ ] Verify RED without requiring live Internet.
- [ ] Implement deterministic validation/extraction boundary and injectable transport/search adapters.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add safe web gateway`.

### Task 6: M5 BrowserTool

**Files:**
- Create: `lola_browser_tool.py`
- Create: `tests/test_browser_tool.py`

**Interfaces:**
- Consumes: ToolRouter/WebGateway policy, WorkSession, M0 lifecycle decisions.
- Produces: bounded browser operations `navigate/snapshot/select/type/scroll/close` and evidence-bearing snapshots.

- [ ] Write failing tests for operation allowlist, no capability escalation from page text, lifecycle suspend/close under pressure/background, validated download handoff and cancellation.
- [ ] Verify RED using fake browser adapter.
- [ ] Implement browser abstraction/lifecycle; no browser engine dependency in cognitive core.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add governed browser tool`.

### Task 7: M6 Artifact Staging

**Files:**
- Create: `lola_artifacts.py`
- Create: `tests/test_artifacts.py`

**Interfaces:**
- Consumes: WorkSession/ToolRouter/evidence refs.
- Produces: `Artifact`, `ArtifactChange`, staged `create/update/diff/preview/commit` operations.

- [ ] Write failing tests for staged update, cancellation before commit, stale-version conflict, destructive approval requirement and provenance retention.
- [ ] Verify RED.
- [ ] Implement atomic/staged artifact workflow and version checks.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add staged work artifacts`.

### Task 8: M7 Skills + ConnectorBus

**Files:**
- Create: `lola_connector_bus.py`
- Create: `lola_skills.py`
- Create: `tests/test_connector_bus.py`

**Interfaces:**
- Consumes: ToolRouter, WorkSession, external provider adapters.
- Produces: `ConnectorCapabilities`, `ConnectorRequest/Result`, `ConnectorBus`; declarative `SkillSpec` that references existing tools without granting authority.

- [ ] Write failing tests for per-provider capability discovery, unsupported verb rejection, skill-no-auto-grant, credential redaction, external evidence classification and offline fallback.
- [ ] Verify RED.
- [ ] Implement connector/skill contracts plus local/web/GitHub adapter seams; Google remains OAuth adapter seam until credentials/config are supplied.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add connector and skill fabric`.

### Task 9: M8 DesktopBridge

**Files:**
- Create: `lola_desktop_bridge.py`
- Create: `tests/test_desktop_bridge.py`

**Interfaces:**
- Consumes: ToolRouter capability policy and platform adapter.
- Produces: separate `ObserveRequest/Result` and `ActionRequest/Result` for approved desktop operations.

- [ ] Write failing tests for observe-vs-act boundary, click/type/open permission, high-impact action denial, resource cancellation and untrusted UI text not becoming authority.
- [ ] Verify RED with fake platform adapter.
- [ ] Implement platform-neutral bridge and explicit operation policy; no unrestricted shell/OS control.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add capability scoped desktop bridge`.

### Task 10: M9 Shared Sessions

**Files:**
- Create: `lola_session_sync.py`
- Create: `tests/test_session_sync.py`

**Interfaces:**
- Consumes: versioned WorkSession/checkpoints/artifact/evidence references.
- Produces: `SyncEnvelope`, `SyncConflict`, `SessionSync.merge(...)`; destination reauthorization result.

- [ ] Write failing tests for Android→Desktop resume, offline queue/replay, concurrent conflict, destructive conflict no-LWW, compact sync and destination capability re-evaluation.
- [ ] Verify RED.
- [ ] Implement deterministic version/conflict protocol; source files remain references unless explicitly transferred.
- [ ] Run tests; verify GREEN.
- [ ] Commit `feat: add cross surface session sync`.

### Task 11: Android Work Chat Integration

**Files:**
- Modify: existing Android Work screen/view-model/service files discovered during implementation; do not invent parallel UI architecture.
- Create: focused Android tests beside the existing Android test layout.

**Interfaces:**
- Consumes: M0–M9 contracts through the existing Android↔LOLA bridge.
- Produces: active workspace chat, safe activity display, source/evidence UI, resource-mode state, read/action permission controls.

- [ ] Map existing Android Work UI and bridge; record exact touched files before editing.
- [ ] Add failing UI/bridge tests for folder→active workspace→chat retrieval, source display, resource state, cancellation and permission prompts.
- [ ] Implement the smallest integration using existing UI patterns; no wholesale Hermes UI clone.
- [ ] Run Android unit/instrumentation tests available in repo; verify GREEN or record environment-limited tests explicitly.
- [ ] Commit `feat: connect Android Work Chat to M0-M9`.

### Task 12: Full Integration and Regression Verification

**Files:**
- Create/modify only integration tests and architecture map/docs needed to describe actual implemented behavior.

**Interfaces:**
- Consumes: complete M0–M9 stack.
- Produces: reproducible verification evidence.

- [ ] Add end-to-end tests: local workspace question; local+web evidence; memory-pressure checkpoint/resume; denied external action; cancellation; shared-session conflict.
- [ ] Run all new M0–M9 tests.
- [ ] Run existing LOLA cognitive smoke, full-chain smoke and stack verification commands documented by `NEW_LOLA.md`.
- [ ] Run repository-wide test/build commands that are available; inspect failures and fix regressions rather than accepting green compilation alone.
- [ ] Re-run affected tests after every fix; capture remaining UNKNOWN/environment limitations.
- [ ] Compare branch against `main` for unintended files/secrets/binaries and verify credentials are absent.
- [ ] Commit `test: verify Work Desktop M0-M9 stack`.

## Completion Gate

Complete means: M0–M9 implemented; Android Work Chat connected; unit/integration tests pass; existing cognitive full-chain/stack verification still passes; resource degradation/cancellation/conflict behavior is demonstrated; no credential leakage; unresolved environment-dependent verification is explicitly disclosed. Do not merge to `main` as part of this plan unless separately requested.