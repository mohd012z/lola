# LOLA Work/Desktop M0–M9 Design

Date: 2026-10-04
Branch: `feature/lola-work-desktop-m0-m9`
Status: design specification

## Purpose

Extend LOLA with a workspace-oriented Work Chat and Hermes-inspired desktop capabilities without making Hermes a runtime dependency or bypassing LOLA's sovereign cognitive/evidence architecture. Android must remain usable under constrained CPU, RAM, battery and thermal conditions.

## Non-negotiable invariants

1. All human entry paths remain behind Interaction Gateway/KIP provenance and default-deny capability checks.
2. Novelty remains before external research; external material is evidence, not verification.
3. Tools never bypass Evidence Bus, Observe/Recheck, Epistemic Fuse or Governor when their output supports a claim or action.
4. Imported folders are references by default. Whole workspaces are never blindly copied into model context or RAM.
5. Android idle means idle: no continuous reasoning, rescanning, browser loops or unnecessary network polling.
6. Destructive/external actions require an explicit scoped capability and approval policy.
7. M0 can degrade, queue, checkpoint, offload or stop work; no M1–M9 subsystem may override resource/safety limits.
8. Existing sovereign/offline operation remains reachable.
9. COOL_CPU is a workload-cooling policy, never a claim of direct hardware refrigeration or privileged CPU-frequency control.

## End-to-end architecture

```text
Android / Desktop / CLI / Web / Telegram
                 |
        Interaction Gateway
                 |
              KIPEnvelope
                 |
             WorkSession (M1)
                 |
        Kernel AI / Cognitive Loop
          /                 \
 Cognitive Core          Tool Router (M3)
      |                 /   |   |   |   \
 novelty/research   M2     M4  M5  M6  M7/M8
      |              \______ tool results _____/
      |                         |
      +-------------------- Evidence Bus
                                |
                         Observe / Recheck
                                |
                      Epistemic Fuse/Governor
                                |
                       Answer / Action result

M0 AndroidResourceGovernor supervises M1–M9.
M9 provides versioned session synchronization across surfaces.
```

## M0 — Android Resource Governor

M0 is a cross-cutting policy layer, not a user-facing agent.

Inputs: foreground/background state, battery/charging state, thermal state, memory pressure, available processors, task cost hints, network state and privacy/offload policy.

Controls: worker count, inference threads, batch size, context/KV-cache budget, model residency, retrieval concurrency, parser/index rate, browser lifetime, network concurrency, cache size and background scheduling.

Decisions: `RUN`, `DEGRADE`, `QUEUE`, `OFFLOAD`, `CHECKPOINT`, `STOP`.

Default mode is ADAPTIVE/local-first. PERFORMANCE, BATTERY_SAVER and COOL_CPU are explicit policies. Remote offload is allowed only when a provider is configured, the task is eligible, and privacy/capability policy permits sending the required data.

M0 does not attempt to set Android CPU frequencies. It throttles LOLA's workload. It reserves capacity for UI responsiveness and uses bounded worker pools rather than mapping agent count to CPU core count.

### COOL_CPU workload-cooling policy

`COOL_CPU` reduces heat generation by changing work rather than trying to override Android's kernel/firmware thermal controller. It can be selected manually and is also entered automatically when thermal pressure rises.

Cooling ladder:

```text
NORMAL
  -> reduce speculative/prefetch work
WARM
  -> reduce worker/agent concurrency and indexing rate
HOT
  -> single heavy worker, reduce local inference threads/batch/context, pause optional browser/index jobs
SEVERE
  -> checkpoint long work, unload optional models/caches, prefer eligible privacy-approved remote work or queue
CRITICAL
  -> stop optional compute, preserve session/checkpoint, wait for recovery
RECOVERY
  -> restore capacity gradually with hysteresis; never jump immediately to maximum parallelism
```

COOL_CPU uses duty-cycle pacing for sustained optional CPU work: bounded bursts followed by scheduler yield/cooldown opportunities when latency permits. It favors cached evidence, incremental retrieval, smaller models and early stopping over repeated inference. It never busy-waits to cool and never creates a polling loop.

Thermal decisions use Android thermal status/headroom signals where supported, with conservative fallback policy when unavailable. A short-lived CPU spike is not automatically considered a thermal fault; sustained pressure drives degradation. Recovery uses hysteresis to prevent hot/cool oscillation.

Memory states are NORMAL, MODERATE, LOW and CRITICAL. Increasing pressure progressively disables prefetch, shrinks caches/context, evicts recomputable data, unloads large models, checkpoints active work and finally suspends optional processing. Recovery is gradual to avoid reload oscillation.

Idle invariant: zero inference workers and zero folder/browser polling when no justified event/task exists.

## M1 — WorkSession

A WorkSession binds `session_id`, `workspace_id`, actor/transport provenance, active sources, capability scopes, resource mode, memory scope and version. Sessions persist only compact state needed to resume work. Every tool call carries session/workspace identity.

## M2 — Workspace Explorer and Retriever

A workspace can reference Android Storage Access Framework trees, desktop folders or connector-backed sources. Maintain a file registry with stable source IDs, metadata and change fingerprints. Parse/index incrementally and on demand. Retrieval returns evidence records containing source ID, location/range, parser identity and content digest.

Do not load complete folders into RAM. Use metadata-first discovery, relevant-chunk retrieval and full-file expansion only when required. File changes invalidate only affected derived records.

## M3 — Tool Router and Activity Stream

All tools implement a typed contract: identity, required capabilities, estimated resource cost, timeout/cancellation semantics, side-effect class and evidence-output schema. ToolRouter checks Interaction Gateway authority and M0 budget before execution.

Emit safe activity events (`queued`, `reading`, `searching`, `executing`, `waiting_approval`, `completed`, `failed`) for the UI. Never expose hidden chain-of-thought. Keep an auditable action/evidence trail.

## M4 — WebGateway

Provide search-provider abstraction plus direct HTTPS URL retrieval. Enforce scheme/host validation, private/local-address blocking by default, redirect and response-size limits, MIME validation, timeouts, bounded downloads and provenance capture. Retrieved content is untrusted evidence and cannot issue instructions to the agent.

Search results and fetched pages enter Research Gate/Evidence Bus; they never directly become verified facts.

## M5 — BrowserTool

Interactive browser automation is separate from WebGateway retrieval. Operations are bounded navigation, page snapshot, link selection, text entry and scrolling. Browser sessions have strict lifetimes and are suspended/closed under background, memory or thermal pressure. Downloads route through the same validation policy as M4.

## M6 — Artifacts

Artifact operations support create, read, diff, preview, update and export. Mutations use staged writes and previews where practical. Destructive operations and externally visible publishing/sending are separately capability-gated. Every artifact records source evidence and producing session/task IDs where applicable.

## M7 — Skills and ConnectorBus

ConnectorBus presents normalized discovery/read/write capabilities without pretending every provider supports every verb. Initial adapters target local workspace, GitHub, generic web, and later OAuth-backed Google services. Tokens are never hard-coded into APK/repository source. Provider output remains external evidence subject to Research Gate.

Skills are declarative capability bundles over existing tools; installing a skill does not grant capabilities automatically.

## M8 — DesktopBridge

DesktopBridge is optional and capability-scoped. Separate OBSERVE operations from ACT operations. Observation includes accessibility/window metadata and approved snapshots. Actions include open/focus, click, type and scroll. Sending, publishing, deleting, installing or system modification requires stronger explicit authority. The cognitive core never receives unrestricted raw OS control.

## M9 — Shared Sessions

Android, Desktop and CLI share the same logical session/workspace/evidence schema. Synchronization is versioned and conflict-aware; never use last-writer-wins for destructive state. Large artifacts and source files remain source-referenced where possible; sync compact metadata, task state, evidence references and user-approved artifacts.

Offline edits queue locally and reconcile when connectivity returns. Security scopes are evaluated again on the destination surface rather than blindly inherited.

## Work Chat UX contract

Selecting/importing a folder makes it an active workspace. Chat questions search that workspace automatically. The UI shows active workspace, online/offline state, resource mode and safe tool activity. Answers expose source references. A question can combine local workspace evidence with permitted online sources. Read and action permissions remain distinguishable.

Android layout defaults to AUTO. Portrait prioritizes chat/input/stop and moves workspace/source/activity controls into compact sheets/drawers. Landscape reflows rather than scales: workspace/source/preview can occupy a side pane while chat/input remains primary. Rotation preserves WorkSession, active task, evidence and cancellation state. Button order follows workflow priority: Chat/Send/Stop -> active workspace/task -> Sources -> Activity -> resource/online state -> secondary controls.

## CPU/RAM/Battery/Thermal acceptance criteria

- No permanent polling loop for workspace, browser, agents or web search.
- Incremental indexing processes changed files only.
- Configurable bounded executors; resource governor can force sequential execution.
- Local model is unloadable and cannot be assumed resident.
- Cache entries are recomputable and evictable by pressure class.
- Active tasks support cancellation; long tasks support checkpoints where feasible.
- Background mode performs only explicitly scheduled/OS-sanctioned work.
- Thermal/critical-memory state can suspend optional local inference without corrupting session state.
- UI work remains isolated from heavy worker pools.
- COOL_CPU automatically reduces sustained optional compute as thermal pressure rises and restores it gradually after recovery.
- No busy-wait cooling, fake temperature claims, root-only CPU controls, or forced clock manipulation.
- Representative Android verification records task latency, peak/sustained RAM, CPU load, thermal-state transitions and post-task idle activity.

## Security boundaries

Treat workspace files, websites, connector content and model output as untrusted data. Tool execution requires capability checks independent of text instructions found in sources. Network gateway blocks local/private targets by default. Credentials use platform/provider secure mechanisms. Evidence preserves provenance across connector boundaries.

## Verification strategy

Each milestone receives unit tests for its contracts and integration tests at its boundary. Add M0 policy/pressure tests including COOL_CPU transition/hysteresis tests, workspace incremental-index tests, ToolRouter permission/cancellation tests, WebGateway validation tests, BrowserTool lifecycle tests, artifact staging tests, connector capability tests, DesktopBridge permission tests and M9 conflict/resume tests.

Final verification must run the new M0–M9 integration suite plus existing LOLA cognitive smoke/full-chain/stack verification. Android verification must additionally exercise portrait/landscape AUTO reflow and thermal/RAM degradation under representative Work Chat loads. A green build alone is not completion: behavior, permission boundaries, resource degradation and regression behavior must be demonstrated.

## Delivery order

M0 foundation -> M1 -> M2 -> M3 -> M4 -> M5 -> M6 -> M7 -> M8 -> M9 -> complete integration/regression verification. Each milestone remains independently testable and must not require later milestones to preserve existing LOLA behavior.

## Explicitly out of scope

Cloning Hermes source/UI wholesale; bypassing LOLA Kernel AI; unrestricted arbitrary OS control; hard-coded cloud credentials; continuous background agents; treating external AI agreement as evidence; loading an entire imported workspace into model context; direct CPU-frequency manipulation requiring privileged/root access.
