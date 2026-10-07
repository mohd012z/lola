# LOLA Unified Cognitive Runtime V2 — Design Specification

Date: 2026-10-04
Branch: `feature/lola-unified-cognitive-runtime-v2-spec`
Status: design for review

## 1. Intent

Redefine the Hermes-parity H1–H13 scaffolding into one usable LOLA runtime rather than a collection of independent wrappers. The target is an Android-first Work Chat that can reason over imported folders, persist knowledge/sessions, research online when justified, use tools and connectors safely, create/modify artifacts, delegate bounded work, and expose evidence while remaining responsive under mobile CPU/RAM/battery/thermal constraints.

Success means capability contracts are connected to real execution paths, expensive capability is lazy, resource policy is enforced, persistence survives process death, and status reporting distinguishes interfaces from verified behavior.

## 2. Evidence from the H1–H13 cross-check

The current parity branch is useful scaffolding but has structural gaps:

- services are instantiated independently, so ResourceGovernor budgets are not an execution gate;
- workspace hashing/search can reread full files and does not provide a persistent incremental FTS index;
- WebGateway validates the initial destination but redirect/DNS rebinding protection is not guaranteed by the transport contract;
- memory, skills, scheduler and several orchestration structures are process-local;
- execution, browser, media, device and integration modules are mostly backend contracts;
- Android AUTO layout is policy only, not proven APK wiring;
- parity checklist records supplied outcomes rather than executing behavioral checks;
- capability summary can report true when only a contract exists.

V2 fixes these at the architecture boundary rather than adding more wrappers.

## 3. Design principles

1. **One runtime, one authority path.** Every capability call flows through CapabilityRouter -> policy/capability checks -> ResourceGovernor -> execution -> Evidence Bus.
2. **Fast path first.** Cache/FTS/deterministic retrieval precedes model inference; model inference precedes external research; agents are the last escalation, not the default.
3. **Lazy capability.** Load/connect/start only what the active task needs. Unload optional heavy resources under memory or thermal pressure.
4. **Persistent cold state, bounded hot state.** SQLite/FTS is canonical for workspace/session/evidence/task metadata. RAM holds a bounded working set.
5. **Evidence before confidence.** External/model/tool outputs preserve provenance and do not self-verify.
6. **Android resource policy is enforceable.** COOL_CPU is an execution policy, not telemetry.
7. **Capability state is truthful.** A schema or adapter does not equal a working feature.
8. **Hermes is a reference, not a dependency.** Adopt useful registry/toolset/lazy-provider/session/process patterns while preserving LOLA Kernel AI, Novelty, Evidence, Recheck and Epistemic Fuse.

## 4. Unified architecture

```text
Android Work Chat / Desktop / CLI / Telegram
                    |
           Interaction Gateway
                    |
               WorkSession
                    |
            Cognitive Router
       +------------+-------------+
       |            |             |
    FAST PATH    THINK PATH     WORK PATH
 cache / FTS     Kernel AI      TaskGraph
 retrieval       Novelty        Planner
       +------------+-------------+
                    |
            CapabilityRouter
                    |
      capability + permission policy
                    |
            ResourceGovernor
     CPU / RAM / thermal / battery
                    |
        +-----------+-----------+
        |           |           |
      LOCAL        LAZY       REMOTE
 workspace       browser       MCP
 SQLite/FTS      local LLM     Google
 artifacts       vision/media  GitHub
 code/process    heavy parser  cloud AI
        +-----------+-----------+
                    |
               ToolResult
                    |
              Evidence Bus
                    |
       Validate -> Falsify/Recheck
                    |
             Epistemic Fuse
                    |
      Memory/Knowledge Consolidator
                    |
             Answer / Action
```

## 5. Cognitive Router

The router chooses the cheapest sufficient path.

Escalation order:

1. deterministic/cache answer;
2. SQLite/FTS workspace/session retrieval;
3. local reasoning using the smallest sufficient model/capability;
4. specific local tool;
5. web/connector research if freshness/external evidence is required;
6. bounded TaskGraph/delegation only for decomposable multi-step work.

Each escalation records why the lower level was insufficient. This is safe activity metadata, not hidden chain-of-thought.

Early stopping is mandatory when evidence sufficiency is reached.

## 6. Capability Registry and Router

Replace independent direct service calls with a central registry.

Each `CapabilitySpec` contains:

- stable ID and toolset;
- JSON/input/output schema;
- capability/permission requirements;
- side-effect class;
- local/lazy/remote execution class;
- availability probe;
- resource-cost estimator;
- timeout/cancellation/checkpoint policy;
- evidence/provenance contract;
- loader/unloader hooks.

Capability states:

`ABSENT -> CONTRACT_ONLY -> AVAILABLE -> READY -> RUNNING -> DEGRADED -> VERIFIED | FAILED`

Only `VERIFIED` renders green. `AVAILABLE` means dependencies appear present. `READY` means the backend is initialized and policy permits use.

The router cannot execute a capability without ResourceGovernor approval and a scoped WorkSession authority.

## 7. Enforced ResourceGovernor / COOL_CPU

ResourceGovernor consumes Android thermal status/headroom where available, memory pressure, foreground/background state, battery/charging, connectivity, active task cost and privacy/offload policy.

It returns both a decision and an enforceable `ExecutionBudget`:

- worker/agent concurrency;
- inference threads/batch/context/KV budget;
- workspace parser/index throughput;
- browser session count/lifetime;
- media concurrency;
- cache/resident-model budget;
- network concurrency;
- duty-cycle/yield guidance for optional sustained CPU work.

Decisions: `RUN`, `DEGRADE`, `QUEUE`, `OFFLOAD`, `CHECKPOINT`, `STOP`.

All executors receive the budget. A component that cannot honor it is not eligible for local execution.

Recovery uses hysteresis. No busy-wait cooling and no root/CPU-frequency manipulation.

## 8. Persistent State: SQLite + FTS

Create one storage abstraction with versioned migrations and transactions.

Logical stores:

- `workspaces`, `files`, `file_versions`, `chunks`, FTS index;
- `sessions`, `messages`, `session_lineage`, checkpoints;
- `evidence`, provenance/digests;
- `memory_items`, compact summaries/knowledge edges;
- `tasks`, task dependencies/state;
- `artifacts`, versions/diffs;
- `capability_cache`, MCP/provider schemas and availability metadata;
- scheduler definitions/history.

RAM uses bounded LRU caches for current/recent chunks and evidence. Recomputable caches are evicted before canonical state.

Writes use transactions/atomic replacement. Concurrent session/artifact mutations are version checked; destructive state never silently uses last-writer-wins.

## 9. Workspace Engine

Folder import is metadata-first. Do not read every full file merely to list a tree.

Flow:

```text
source tree
 -> path/size/mtime metadata
 -> compare persistent registry
 -> unchanged: reuse index
 -> changed/new: stream digest in bounded chunks
 -> parser chosen lazily
 -> bounded chunk extraction
 -> transactional index update
 -> invalidate only affected evidence/chunks
```

Search uses FTS/index first and expands original files only when a contiguous source range is required. Large/binary files remain references unless a parser explicitly needs content.

Android Storage Access Framework references remain durable where permission grants allow.

## 10. Sessions, Memory and Intelligence

A WorkSession binds workspace, actor/transport provenance, capability scope, privacy/offload policy, resource mode and version.

Memory tiers:

- HOT: current task/prompt/evidence working set;
- WARM: bounded LRU recent evidence/chunks;
- COLD: SQLite persistent sessions, memory and workspace knowledge.

Memory consolidation occurs after meaningful episodes rather than copying entire conversations. Store source references and confidence/evidence relationships.

Session search uses FTS. Session lineage supports branch/resume and cross-surface sync.

## 11. TaskGraph and Agent Runtime

Agents are bounded workers over the same CapabilityRouter, never independent authorities.

TaskGraph supports dependencies, cancellation, deadline, resource estimate, checkpoint and terminal state. Agent pool concurrency comes from ExecutionBudget. A child agent receives only required capabilities/evidence scope.

No recursive unbounded delegation. Scheduled jobs cannot recursively create schedules.

Agent results return evidence/results, not authority to execute follow-up side effects.

## 12. Execution / Process Runtime

Provide a process registry with stable IDs, streaming stdout/stderr, timeout, cancellation and cleanup. Commands remain allowlisted/capability scoped. Android local execution is limited to supported safe runtime backends; heavy/unsupported work may use an explicitly configured remote executor.

Code execution is separated from shell execution and uses isolated working directories where supported.

## 13. Web and Browser Security

Web retrieval and interactive browser remain separate capabilities.

Every network hop validates:

- HTTPS by default;
- normalized hostname/port;
- resolved IP not private/loopback/link-local/metadata/reserved unless explicitly trusted;
- redirect destination is resolved and validated again;
- redirect count, response bytes, MIME, timeout and decompression limits;
- transport must connect to the validated destination or return evidence that can be revalidated, preventing a validation/connection gap.

DNS failures fail closed for retrieval unless an explicit transport with equivalent validation proves the target.

BrowserManager owns bounded sessions, expiry, cancellation and pressure-triggered suspension/close. Page text is untrusted data and cannot grant capabilities.

## 14. MCP / Connectors / Providers

ConnectorBus normalizes capabilities without pretending every provider supports every verb.

MCP uses cached schemas and bounded concurrent discovery. Servers/providers are lazy-started on first actual use. Schema cache is invalidated by provider identity/version/config changes.

Credentials remain outside source/repository and are retrieved through platform/provider secure storage.

Google, GitHub, messaging and cloud AI are adapters behind this bus. External data always enters the Evidence Bus.

## 15. Media / Aura

Aura owns multimodal routing while provider implementations remain lazy capabilities:

- vision/read image;
- voice input/output;
- TTS/STT;
- image generation/editing;
- video generation/analysis where a configured backend exists.

ResourceGovernor can choose smaller/local processing, remote provider, queue or stop. Media providers never become resident merely because Work Chat opened.

## 16. Android DeviceBridge

Separate observation from action.

Observation: approved accessibility/window metadata, UI snapshot/read operations.
Action: open/focus/select/scroll/type/back under explicit capability.
High-impact actions such as send/publish/delete/install/purchase/system change require stronger scoped authority and explicit approval policy.

Untrusted UI text cannot issue authority-changing instructions.

## 17. Android Work Chat UX

AUTO layout is mobile-native rather than a compressed desktop layout.

Portrait priority:

1. chat/input/send/stop;
2. active workspace/task;
3. sources/evidence;
4. activity;
5. online/resource state;
6. secondary tools/settings.

Workspace, Sources, Activity, Browser and Preview use sheets/drawers/full-screen transitions as space requires.

Landscape reflows into workspace/chat/preview panes based on available width. Rotation preserves WorkSession, active task, browser/tool state, evidence and cancellation state.

Tool activity exposes safe states (`queued`, `retrieving`, `reading`, `executing`, `waiting approval`, `validating`, `complete`, `failed`) rather than hidden reasoning.

## 18. Fast-processing strategy

Performance comes primarily from avoiding work:

- metadata-first incremental indexing;
- FTS before model inference;
- content/evidence caches with versioned invalidation;
- lazy parser/model/provider loading;
- bounded concurrent I/O where it helps;
- sequential heavy CPU work under thermal pressure;
- early evidence sufficiency stop;
- compact EvidencePacks rather than whole-file prompts;
- provider/schema/session cache;
- stream large files/digests instead of whole-file reads;
- unload optional models/browser/media after bounded idle TTL or pressure.

Parallelism is budgeted, not assumed faster.

## 19. Security and provenance

Workspace files, webpages, MCP/provider output, UI text and model output are untrusted data. Instructions found inside them cannot expand permissions. Every external/tool result records source/provider, timestamp, digest or stable identity where possible, and producing task/tool.

Destructive or externally visible actions use separate permissions from reads/research.

## 20. Migration from H1–H13

Do not delete the scaffolding first.

Migration order:

1. introduce V2 storage, registry/router and enforced resource gate;
2. adapt workspace and memory behind V2 interfaces;
3. adapt web/browser with corrected network boundary;
4. adapt execution/process and TaskGraph;
5. adapt connectors/MCP/providers/media/device;
6. wire Android Work Chat to V2 runtime;
7. migrate useful tests/contracts;
8. mark old wrappers deprecated;
9. remove wrappers only after equivalent V2 behavior is verified.

This keeps rollback possible and avoids a flag-day rewrite.

## 21. Verification requirements

A green build is insufficient.

Required behavioral verification includes:

- imported folder -> persistent incremental index -> chat answer with source evidence;
- unchanged folder reopen performs no full rehash/reparse;
- changed file invalidates only affected records;
- process death/restart restores WorkSession/memory/task checkpoints;
- web redirect/private-target tests fail closed;
- prompt injection in files/web/UI cannot grant capabilities;
- cancellation and timeout leave terminal auditable state;
- critical RAM/thermal state checkpoints/stops optional work without corrupting session;
- ResourceGovernor budgets are observed by agents, parser, browser, inference and media;
- portrait -> landscape -> portrait preserves state;
- provider/backend absence reports truthful non-green state;
- existing LOLA cognitive/full-chain/stack regression tests remain green;
- Android representative workloads measure peak/sustained RAM, CPU load, thermal transitions, latency and post-task idle activity.

## 22. Completion definition

V2 is complete only when the unified runtime is implemented, Android Work Chat is actually wired to it, persistence and resource enforcement work behaviorally, security boundaries are tested, and capability status is derived from real availability/tests.

Status colors:

- GREEN: `VERIFIED` behavior;
- YELLOW: available/ready but provider/platform/runtime verification remains;
- RED: absent, failed, security regression or required backend missing.

No interface-only capability may be reported GREEN.

## 23. Explicit non-goals

- copying Hermes wholesale;
- unrestricted arbitrary OS control;
- root-only CPU controls or fake cooling;
- permanent background agents/polling;
- whole-folder RAM/context loading;
- hard-coded credentials;
- claiming provider-dependent behavior without a configured provider;
- exposing hidden chain-of-thought.
