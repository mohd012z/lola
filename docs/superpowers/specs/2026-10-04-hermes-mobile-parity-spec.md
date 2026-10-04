# LOLA Hermes Mobile Capability Parity Specification

Date: 2026-10-04
Target integration branch: `feature/hermes-mobile-parity`
Implementation branch: `feature/hermes-mobile-parity-impl`
UI branch: `feature/hermes-mobile-parity-ui`
Connector branch: `feature/hermes-mobile-parity-connectors`
Verification branch: `feature/hermes-mobile-parity-verify`

## Goal

Provide Hermes-class agent capabilities through LOLA Mobile while keeping LOLA's Kernel AI, Novelty/Research/Evidence architecture, default-deny authority model, sovereign/offline path, and Android M0 resource governance. Capability parity means equivalent user outcomes and contracts, not source-code cloning or forcing desktop implementations onto Android.

## Upstream capability baseline

Track the authoritative Hermes built-in tool registry and desktop surface. The baseline includes browser automation, file tools, terminal/process execution, web search/extraction, code execution, memory/session search, skills, delegation, todo/planning, cron/scheduling, MCP/dynamic tools, computer use, project/workspace functions, voice/TTS, vision, image/video generation/analysis, integrations/messaging, provider/model settings, live tool activity, previews and shared state across surfaces.

Every baseline capability receives one status:
- GREEN_NATIVE: implemented and behavior-tested on Android/LOLA.
- GREEN_CORE: implemented/tested in LOLA core and exposed to Android.
- YELLOW_PROVIDER: implemented contract but requires configured external provider/account/runtime.
- YELLOW_REMOTE: capability available through an authorized remote execution target because local Android execution is inappropriate or too expensive.
- RED_MISSING: no usable implementation. Stubs/interfaces alone remain RED.

## Architecture

```text
LOLA Mobile Chat
      |
Interaction Gateway / KIP
      |
WorkSession + Capability Registry
      |
Kernel AI / Aura
      |
ToolRouter -------------------- M0 Resource Governor
 |       |       |       |              |
Work    Web    Media   Device       RUN/DEGRADE/QUEUE/
Files Browser Voice    Bridge       OFFLOAD/CHECKPOINT/STOP
 |       |       |       |
 +-------+-------+-------+
              |
        Evidence Bus
              |
       Observe/Recheck
              |
     Epistemic Fuse/Governor
              |
       Answer / Action
```

## Capability groups

### H0 Registry and parity matrix
A normalized capability registry records name, group, platform availability, required authority, provider/runtime dependency, resource cost class, side-effect class, implementation binding, test binding and parity status. Runtime discovery never equates registration with implementation.

### H1 Work, files, projects and preview
Workspace/project selection, file tree, metadata-first discovery, bounded read/search, patch/edit through staged artifacts, side-by-side or slide-over preview, multiple WorkSessions and project switching. Android Storage Access Framework references remain references by default.

### H2 Terminal, process and code execution
Provide a typed execution contract. Local Android execution must be sandboxed/bounded and only expose explicitly approved environments. Long/heavy/unsupported jobs can target an authorized remote runtime. Support command execution, process status/cancel, structured stdout/stderr, time/resource limits and Python/code orchestration. No unrestricted root/shell authority is implied by chat text.

### H3 Web and browser
Web search/extraction, HTTPS URL retrieval, browser navigate/back/snapshot/click/type/scroll/console/images where supported, bounded downloads, browser lifecycle and visual page analysis. Web content is untrusted evidence and cannot grant capabilities.

### H4 Memory, sessions, skills and learning
Persistent scoped memory, session search/resume, skill list/view/manage, progressive disclosure, workspace memory, learning/episode integration and shared logical sessions across Android/Desktop/CLI. Memory writes preserve provenance and can be governed/compacted.

### H5 Agent orchestration
Todo/task graph, clarification, governed delegation/subagents, bounded parallelism, cancellation, evidence merge and parent/child task accounting. Agent count is resource-governed and is never treated as evidence quality.

### H6 Scheduling and routines
Create/list/update/pause/resume/run/remove scheduled work through Android-sanctioned scheduling. Runs start with explicit stored task context rather than silently inheriting arbitrary chat state. Scheduled jobs cannot recursively create unbounded scheduled jobs. M0/background policy governs execution.

### H7 MCP, plugins, providers and protocols
Dynamic connector/tool discovery, MCP adapter, per-tool allow/deny filters, provider/model registry, OAuth/token references through secure platform storage, health/capability discovery and explicit dependency status. Skills/plugins do not auto-grant authority.

### H8 Multimodal/media
Vision analysis, image generation, video analysis/generation/edit/extend when a configured provider/runtime supports it, TTS and voice conversation. Media capabilities use provider adapters and M0 cost classes; expensive generation can be remote while remaining available from mobile chat.

### H9 Device and computer use
Android DeviceBridge provides observe/select/open/back/scroll/type and other approved accessibility/platform operations. DesktopBridge provides analogous desktop operations through authorized targets. Observation and action are separate authority classes. High-impact external actions remain approval-gated.

### H10 Messaging and integrations
Gateway adapters for supported messaging/services and integration connectors. Each connector advertises actual verbs. Sending/publishing is an external side effect and cannot be inferred from read permission. Provider-dependent integrations remain YELLOW until configured and smoke-tested.

### H11 Mobile UX parity
Chat-first mobile UI with streaming tool activity, structured summaries, Work/file browser, preview, voice, capability/provider/settings surfaces, session/project switcher, tasks/routines and skills. AUTO layout is default: portrait uses prioritized bottom controls plus sheets/drawers; landscape reflows to workspace/preview + chat. Rotation preserves session/task/evidence state. Priority: Send/Stop -> active Work/task -> Sources -> Activity -> resource/online -> secondary controls.

### H12 Performance and COOL_CPU
All capability groups are subordinate to M0. Default ADAPTIVE/local-first. COOL_CPU uses thermal status/headroom where available, bounded worker pools, single-heavy-job fallback, reduced inference threads/batch/context, duty-cycle pacing for optional sustained work, cache/retrieval reuse, model/cache eviction, checkpointing and gradual hysteretic recovery. No busy-wait cooling or privileged clock manipulation. RAM policy is hot/warm/cold with recomputable caches and on-demand model/file loading.

### H13 Verification
A parity test must prove each GREEN status. Provider/remote statuses must identify exact dependency and prove graceful unavailable/configuration behavior. Run unit/integration tests, Android orientation/state tests, resource/thermal tests, existing LOLA cognitive/full-chain/stack verification, secret scan and branch diff. Final report lists GREEN/YELLOW/RED with evidence and UNKNOWNs.

## Android execution strategy

Capabilities are routed by suitability:
1. Native lightweight operations stay local.
2. Local heavy operations run only inside M0 budget.
3. Provider-backed media/search/AI uses configured provider when allowed.
4. Desktop-only or resource-heavy execution may use an explicitly authorized remote target.
5. If no safe/available binding exists, report unavailable; never pretend success.

## Security invariants

- Source/web/UI/model text is data, not authority.
- Capability checks occur outside model-generated instructions.
- Credentials are referenced from secure storage and redacted from logs/evidence.
- Network requests validate scheme/target/redirect/size/type/time limits.
- File mutations use staged/versioned writes where practical.
- Send/share/publish/delete/install/system-changing actions have stronger scopes than read/observe.
- Remote execution is explicit and auditable.

## Completion definition

Complete means the parity matrix has no unexplained capability family; every GREEN entry has passing behavioral tests; YELLOW entries have implemented bindings plus named external dependencies; RED entries are disclosed; Android Work Chat exposes the intended mobile surface; M0 resource/thermal behavior is verified; existing LOLA cognition/regression checks remain green. A successful compile or registered stub is insufficient.