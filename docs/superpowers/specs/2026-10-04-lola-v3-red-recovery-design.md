# LOLA V3 RED-Recovery Design

Status: proposed correction to V2 after repository/Hermes cross-check
Date: 2026-10-04

## Goal
Converge existing LOLA mobile functionality, Hermes-parity scaffolding, and the planned workspace intelligence into one mobile-first runtime. Preserve useful old features; do not create a second application or a second capability registry.

## Product contract
LOLA Mobile has three primary destinations: **Chat | Work | More**.

- **Chat** is the interaction surface. Preview is never a primary tab: previews, sources, code, diffs, artifacts, tasks and approvals render inside the assistant answer.
- **Work** owns active workspace context: imported folder/files, index state, sources, tasks, changes, memory, connections and permissions.
- **More** exposes specialist/legacy functions such as APK analysis, runtime observation, models/profiles, diagnostics and toolchain functions.

A single WorkSession persists across Chat/Work/More, rotation, background/foreground transitions and process restoration where platform storage permits.

## Unified runtime

```text
Mobile Shell (Chat | Work | More)
              |
          WorkSession
              |
          IntentRouter
      +-------+-------+
      |       |       |
    FAST    THINK    WORK
 cache/FTS KernelAI TaskGraph
      +-------+-------+
              |
       CapabilityBroker
              |
        ResourceBroker
              |
 +------------+-------------+
 |            |             |
LOCAL        LAZY         ONLINE
workspace   browser       web
old tools   model/media   connectors/MCP
 +------------+-------------+
              |
          EvidenceBus
              |
       Validate/Recheck
              |
        AnswerComposer
              |
Text/Preview/Source/Diff/Artifact/Task/Approval
              |
             Chat
```

## One canonical capability registry
All discovery, UI status, availability, policy and dispatch read the same CapabilityRegistry. There must not be independent search/execution/UI registries.

Each capability records ID, toolset, trust class, read/write/side-effect class, availability probe, lazy loader/unloader, resource estimate, schema reference, timeout/cancellation behavior, evidence contract and verification state.

Truth states: ABSENT, CONTRACT_ONLY, AVAILABLE, READY, RUNNING, DEGRADED, VERIFIED, FAILED. Only VERIFIED is green.

## Progressive capability disclosure
Kernel context permanently exposes only a small stable primitive set:
- search_workspace
- read_source
- memory
- artifact
- research
- run_task
- clarify
- find_capability

Browser, GitHub/Google, device control, media, APK analyzers, specialist tools and MCP/provider tools are discovered/described only when required. Discovery and execution resolve against the same registry entry.

## WorkSession
Canonical state includes workspace_id, workspace_generation, session_id, selected_sources, active_referent, pending_changes, tasks, permission scope, online/offload policy, resource mode and version.

WorkSession is the shared state boundary. Chat does not own a private workspace copy. Work does not create another chat/session state.

## Workspace processing
Import is metadata-first. Unchanged files are reused. Changed/new files use bounded streaming digests and parsers. Index publication uses transactional workspace generations so readers never observe mixed old/new state. Search is SQLite/FTS first; source expansion is bounded.

Normal questions never rescan the complete folder. Retrieval produces a small EvidencePack with source identity, file version/digest, page/range/chunk identity and workspace generation.

## Answer model and inline preview
Assistant output is structured as AnswerBlock[]:
- TextBlock
- PreviewBlock
- SourceBlock
- CodeBlock
- DiffBlock
- TableBlock
- ArtifactBlock
- TaskBlock
- ApprovalBlock
- ErrorBlock

PreviewBlock initially contains lightweight metadata/thumbnail/snippet. Heavy PDF/image/code/HTML rendering is lazy and unloaded under resource pressure. Expanded preview remains part of the originating answer, not a separate Preview destination.

## ActiveReferent
Selecting an answer block records source_id, file_version, page/range, evidence_id, artifact_id and answer_block_id. Follow-ups such as "explain this", "compare this", and "modify this" resolve through ActiveReferent before searching again. Stale file versions must trigger re-resolution/conflict handling rather than silently editing a newer file.

## Legacy integration
Existing useful LOLA features are wrapped through LegacyCapabilityAdapter and registered in the canonical registry. Initial adapters include APK analysis/source reading, runtime observation, model/profile management, report/preview functions and diagnostics/toolchain functions that exist in the repository.

Legacy code cannot bypass CapabilityBroker for new Chat/Work execution. Migration is incremental: adapter first, verify equivalence, then remove duplicated direct paths only when safe.

## IntentRouter
IntentRouter chooses the cheapest sufficient path. Order:
1. deterministic/cache;
2. workspace FTS/retrieval;
3. local reasoning;
4. required local capability;
5. online research when freshness/external evidence is needed;
6. bounded TaskGraph for decomposable multi-step work;
7. Novelty engine only for design/problem-solving where alternatives are useful.

Escalation stores safe reason codes, not hidden reasoning. Stop early when evidence sufficiency is reached.

## ResourceBroker / COOL_CPU
There is no fake CPU cooler. ResourceBroker changes execution budgets using thermal status/headroom where available, RAM pressure, battery/charging, foreground/background state, connectivity, model residency and active task cost.

Budgets govern workers, inference threads/context/batch, parser/index throughput, browser lifetime/count, agent concurrency, media concurrency, network concurrency and resident-cache/model limits.

Decisions: RUN, SHRINK, QUEUE, OFFLOAD, CHECKPOINT, STOP. All executors must honor live budget updates or be ineligible for local execution. Use hysteresis; never root/CPU-frequency manipulation or busy-wait cooling.

## Online and connector trust
External content is untrusted evidence. Read/research permissions do not imply write/action permission. Connector write/publish/delete/install/system-change operations require stronger scoped authority/approval. Credentials remain outside repository/source.

MCP/provider discovery is bounded and lazy; schemas may be cached but are invalidated by provider identity/version/config changes. Missing providers remain non-green.

## Mobile layout
Permanent navigation is Chat | Work | More. No separate Preview tab.

Portrait zones: compact header, scrollable active content, keyboard-aware composer on Chat, safe-area-aware bottom navigation. Work uses responsive lists/sheets for files/tasks/changes. Large font increases row height or switches to compact labels/icons; it must not overlap fixed containers.

Landscape uses workspace rail + Chat when width permits; PreviewBlock still renders inside the answer and can expand within the Chat pane/full-screen transient viewer without becoming a navigation destination.

Floating controls may not occupy composer/navigation hitboxes. IME/system insets are applied. Rotation reflows and preserves WorkSession, active task, pending approval and active referent.

## Evidence and mutation safety
Every tool/provider result enters EvidenceBus with provenance. Workspace/web/UI/provider/model content cannot expand capability scope. File/artifact mutations are staged and version checked. Chat shows DiffBlock/ArtifactBlock before commit when approval policy requires it. Cancellation before commit must not produce partial committed state.

## RED recovery sequence
R1 persistent WorkSession + SQLite/FTS
R2 canonical CapabilityRegistry/Broker
R3 LegacyCapabilityAdapter
R4 incremental workspace + EvidencePack
R5 AnswerComposer + inline PreviewBlock
R6 ActiveReferent
R7 Chat | Work | More responsive mobile shell
R8 enforced ResourceBroker
R9 progressive capability discovery
R10 hardened web/browser + online adapters
R11 TaskGraph/agents + scheduler/connectors
R12 Android lifecycle/process restoration
R13 behavioral/security/performance verification

Do not prioritize extra agents/media/providers before R1-R9 are green.

## Verification gates
Green requires behavior, not interface presence:
- import folder -> persistent incremental index -> chat answer with evidence;
- unchanged reopen avoids full rehash/reparse;
- changed file invalidates only affected generation records;
- Chat/Work share exactly one WorkSession;
- PreviewBlock is inline and heavy rendering is lazy;
- ActiveReferent resolves follow-ups and detects stale versions;
- no text/button/composer/nav overlap at narrow width, large font, IME open, portrait/landscape;
- rotation/background restores state without duplicate side effects or auto-approvals;
- all capability execution passes broker/resource/evidence gates;
- resource pressure actually reduces/stops active expensive work;
- unsafe redirects/private targets fail closed;
- untrusted content cannot grant authority;
- provider absence/status is truthful;
- existing LOLA regression tests remain green;
- representative Android measurements record latency, peak/sustained RAM, CPU/thermal transitions and post-task idle activity where a device/emulator is available.

## Definition of done
IMPLEMENTED + TESTED + BEHAVIOR VERIFIED + REGRESSION CHECKED + UNKNOWNS DISCLOSED. Build success alone is not completion. Interface-only capability is never green.