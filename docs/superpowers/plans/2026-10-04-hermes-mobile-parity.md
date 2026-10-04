# LOLA Hermes Mobile Capability Parity Implementation Plan

**Goal:** Implement Hermes-class capability families inside LOLA with Android-native interaction, while preserving LOLA Kernel AI/Aura, evidence/recheck, default-deny security, M0 low-heat/low-RAM resource governance, and sovereign/offline operation.

**Base architecture:** Extend the existing M0-M9 design. Capability parity means semantic capability coverage, not copying Hermes source or forcing desktop implementations onto Android.

## Upstream capability inventory to track

Hermes current registry documents approximately 100 built-in tools, platform/config dependent. Parity families: browser core/vision/exec/vault, files, terminal/process, web search/extract, code execution, project/workspaces, memory/session search, skills, todo/clarify, delegation, cron, connections/MCP, computer use, vision/image/TTS/video, messaging/integrations, provider/model/settings, previews/live tool activity, and protocol surfaces such as MCP/ACP.

Every capability receives one status: `GREEN_NATIVE`, `GREEN_LOCAL`, `YELLOW_CONNECTOR`, `YELLOW_REMOTE`, `BLOCKED_POLICY`, or `RED_MISSING`. No capability may be silently omitted.

## H0 — Capability Registry and parity matrix

Create a machine-readable LOLA capability registry with stable IDs, category, verbs, platform support, execution backend, required permissions, resource cost class, evidence behavior, and parity status. Add tests requiring every inventoried Hermes family to map to a LOLA implementation or explicit non-green state.

## H1 — Workspaces / projects / files / previews

Build on M1/M2/M6: named multi-folder Work projects, active project switching, file tree, search/read/create/patch/diff, artifact preview, side-sheet portrait preview and side-by-side landscape preview. Whole folders remain references and retrieval remains bounded.

## H2 — Terminal / process / code execution

Add governed execution contracts. Android local execution is sandboxed/allowlisted where supported; heavy or unavailable execution uses an explicitly configured remote backend. No unrestricted shell authority is granted by chat text. Process start/status/cancel/output are auditable and resource-governed. Code execution can orchestrate multiple LOLA tools only through ToolRouter permissions.

## H3 — Web / search / browser

Build on M4/M5: web search, extraction, navigation, snapshot, back/forward, select/click, type, scroll, page images, console/error evidence where backend supports it, and browser vision through Aura. Direct URL content remains untrusted evidence. Android browser lifetime is governed by COOL_CPU/RAM pressure.

## H4 — Memory / session recall / learning / skills

Expose LOLA memory through explicit save/recall/search contracts; add FTS-style session discovery and bounded scroll/read. Skills remain portable declarative procedures and never grant capabilities automatically. Learning writes require provenance and confidence; external AI agreement is not evidence.

## H5 — Agent orchestration / todo / clarify / delegation

Add TaskGraph/todo state, clarification contract, governed delegation and bounded parallel agents. Agent count is resource-governed and cannot bypass M0. Child agents inherit only explicitly delegated capabilities and evidence scope. Add cancellation and aggregate evidence tests.

## H6 — Scheduling / automation

Add create/list/update/pause/resume/run/remove scheduled jobs. Jobs start in fresh bounded sessions, cannot recursively create uncontrolled schedules, and obey Android OS background limits plus M0. Delivery to external services requires separate connector capability.

## H7 — MCP / connections / provider management / protocol surfaces

Implement MCP client adapter for remote HTTP and platform-supported local transports, dynamic tool discovery, include/exclude filters, resources/prompts where supported, OAuth/credential handoff through secure storage, and ToolRouter registration. Add a LOLA MCP server surface for approved capabilities. Add ACP/editor adapter only where protocol/runtime support exists. Provider/model settings remain UI-configurable and credentials never enter repository source.

## H8 — Multimodal media

Integrate Aura vision, image generation provider adapters, TTS/voice, video analysis/generation provider adapters, and media artifact previews. Prefer remote/provider execution for thermally expensive generation on Android unless a suitable local backend is explicitly enabled. Media operations obey M0 and artifact provenance.

## H9 — Device/computer use

Extend M8 with Android DeviceBridge plus DesktopBridge. Separate OBSERVE from ACT. Android uses approved accessibility/platform APIs only after explicit user enablement. Click/type/scroll/open are capability-scoped. Sensitive/destructive/external actions require stronger authority and cannot be inferred from webpage/file instructions.

## H10 — Messaging and integrations

Normalize Telegram/Discord/Slack/other available transports behind ConnectorBus instead of embedding provider logic in Kernel AI. Add Home Assistant/Spotify-like integration slots as connectors rather than mandatory core dependencies. Each connector advertises actual verbs and authentication requirements.

## H11 — Mobile Desktop-class UX

AUTO orientation is default. Portrait: chat-first, bottom toolbar ordered `Add -> Voice -> Tools -> Stop/Send`; Work, Sources, Activity, Preview and Settings are sheets/drawers. Landscape: reflow into Work/Files pane + Chat + optional Preview, with primary actions fixed and secondary controls collapsed. Preserve session/task/evidence across rotation, keyboard changes and fold/resolution changes. Tool activity exposes safe progress, never hidden chain-of-thought.

## H12 — M0 performance/thermal integration

All H1-H11 operations submit TaskCost to M0. COOL_CPU ladder: normal -> warm -> hot -> severe -> critical -> recovery. Reduce speculative work, concurrency, indexing, inference threads/batch/context, browser lifetime and media work before severe heat. Use cache/incremental retrieval/early stop; never busy-wait. RAM pressure evicts recomputable data and unloads optional models. Idle must return to near-zero optional work.

## H13 — Verification and parity gate

Test each capability family and generate `docs/HERMES_PARITY_MATRIX.md` from registry/test evidence. Required scenarios: Work folder Q&A; patch/diff/test; web+local comparison; browser interaction; memory/session search; skill use; delegated task cancellation; scheduled job lifecycle; MCP discovery/filter/tool call; voice/vision/media provider seam; Android DeviceBridge permission denial/allow; portrait-landscape rotation; critical RAM checkpoint/resume; thermal COOL_CPU degradation/recovery; connector offline/auth failure; cross-surface session conflict.

Run existing LOLA cognitive/full-chain/stack verification after parity tests. A successful build is insufficient. Completion requires behavior verification and no unexplained RED entries. Platform/provider-dependent capabilities may remain YELLOW only when the registry names the exact dependency and fallback.

## Delivery branches

- `feature/hermes-mobile-parity-plan`: this plan and parity inventory.
- `feature/hermes-mobile-parity-impl`: H0-H10 core capability contracts/implementations.
- `feature/hermes-mobile-parity-ui`: H11 Android UI/reflow.
- `feature/hermes-mobile-parity-connectors`: H7/H10 provider/MCP integrations.
- `feature/hermes-mobile-parity-verify`: H12/H13 tests/measurement/parity report.
- `feature/hermes-mobile-parity`: integration target after verification; do not merge to main without separate approval.

## TDD execution order

For each H-stage: write failing contract/unit tests -> verify RED -> implement minimal complete behavior -> verify GREEN -> integration/regression test -> commit. Do not mark capability GREEN from interface stubs. Do not claim Android runtime/thermal results unless measured on an Android runtime/device or emulator capable of exposing the relevant signal.
