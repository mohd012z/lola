# Phase A — User-Facing Agent in the Chat Screen — v1

Makes the merged brain tool-agent (#206) **user-facing**. #206 proved the agent
works (cloud plans, lola tools execute, LOCAL_ONLY no-upload, LOCAL_DOWN) but it
was reachable only from tests. Phase A wires it into the existing
`LolaLiveChatScreen` so a user can flip **Agent ON**, watch the run happen live,
and see which lola tools the cloud model called. Base: #206 head `f89deaf`
(branch stacks on it; merges after it, or rebase on main once it lands).

## The deep-dive findings that shaped this slice

Quality review of `LolaLiveChatScreen` (131 lines) found the plumbing strong
(sealed state machine, P45 stop semantics, privacy routing chips, typed errors)
but the experience one-shot. Three gaps this slice closes:
1. **No progress** — `submit()` suspends to full completion → a bare spinner for
   the whole multi-round agent loop. An agent must show activity.
2. **Rich schema underused** — `LolaResponseV1` has room for provenance; the
   agent's via/status/rounds/tool-trace is exactly that data, previously wasted.
3. **Latent ANR** — the brain's `local_answer` handler bridges the suspend GGUF
   engine with `runBlocking`; if the agent ran on the Main dispatcher, on-device
   inference would block the UI thread. **Fixed by running the whole agent on
   `Dispatchers.Default`.**

## What is built

### Progress contract
- **`engine/AgentEvent`** — one small data class: `phase` (`ROUND` /
  `TOOL_CALL` / `TOOL_RESULT` / `SERVE_LOCAL` / `AGENT_DONE`), `round`, `tool`,
  `detail` (truncated args / result length / error). No Android, no coroutines.
- **`engine/ToolCallAgent.run`** gains `onEvent: ((AgentEvent) -> Unit)? = null`
  — emits `ROUND` before each provider round and `TOOL_CALL`/`TOOL_RESULT` per
  tool. `null` = no-op: byte-for-byte the prior behavior (backward-compat
  invariant; all existing callers unaffected).

### Orchestration
- **`brain/BrainToolAgent.answer`** threads `onEvent` through to the loop and
  emits `SERVE_LOCAL` (cloud-down → on-device) and a terminal `AGENT_DONE`.
- **`runtime/LolaRuntimeController.submitAgent(prompt, onEvent)`** — agent mode
  with the **same lifecycle contract as `submit`**: session row, per-request
  `Cancellation` token, `stopCurrent()`/`cancelAll()` honored, `finally` cleanup.
  Routed through `BrainToolAgent`. No ready cloud configured → a not-ready stub
  makes it fall back to the on-device engine too (prompt never uploaded;
  both-down → `LOCAL_DOWN`, not a crash). Returns `AgentRuntimeAnswer(session,
  BrainToolAnswer)`.

### Transport + UI
- **`chat/LolaChatBridge.submitAgent`** — wraps the run in
  `withContext(Dispatchers.Default)` (the ANR guard) and hops each event back to
  `Dispatchers.Main` before invoking the UI callback (only when a callback is
  wired). `ChatBridgeState.Ready` gains `agent: AgentInfo?` (via/status/rounds/
  tools). Non-agent `submit()` is untouched.
- **`chat/LolaLiveChatScreen`** —
  - **Agent toggle** (`FilterChip` "Agent ON/OFF") that supersedes the routing
    chips (they disable while Agent is on) — the agent path is
    cloud-orchestrated with on-device tools; `RoutingMode` stays a routing
    concept (no enum pollution).
  - **Live progress line** under the spinner ("agent • round 2 • calling
    local_answer") fed by `bridge.onAgentEvent` (wired in `DisposableEffect`,
    cleared on dispose — no stale state).
  - **AGENT provenance card** under the answer: `via <cloud|local> • <status> •
    N rounds` + the tools the model called (or "No tools needed").
  - Button becomes **Run** in agent mode; header shows `AGENT`.

## The path

```
Screen (Agent ON) -> bridge.submitAgent(prompt)
  |  onAgentEvent wired (main-thread callback)
  +-- withContext(Dispatchers.Default)                    <- ANR guard
        |  controller.submitAgent(prompt, onEvent)
        |    session + Cancellation token (same as submit)
        |    cloud = first configured provider (or not-ready stub)
        +-- BrainToolAgent(cloud, local).answer(clean, token, onEvent)
              |  cloud ready?  NO -> SERVE_LOCAL event; local.generate; AGENT_DONE
              |                 (prompt NEVER uploaded — LOCAL_ONLY invariant)
              +-- YES -> ToolCallAgent(maxRounds).run(onEvent=onEvent)
                          round N: ROUND event
                          tool call: TOOL_CALL event -> registry.execute
                                    -> TOOL_RESULT event (ok(len) / error)
                          ... until text answer (DONE) / cap (MAX_ROUNDS) / Stop
              |  AGENT_DONE event
              v
            BrainToolAnswer(via, status, rounds, toolCalls)
  v
ChatBridgeState.Ready(response, provider="agent-<via>", agent=AgentInfo(trace))
  -> screen renders the answer + the AGENT provenance card
```

## Design decisions

1. **`onEvent` defaults to `null`** so every existing `ToolCallAgent.run` /
   `BrainToolAgent.answer` / controller call is source- and behavior-compatible.
   The capability is additive; no caller must change.
2. **The ANR guard is the load-bearing fact.** The brain's `local_answer`
   handler is a `runBlocking` over the suspend GGUF engine; running the agent on
   the main thread would block on on-device inference. The whole agent is
   dispatched to `Dispatchers.Default`; events hop back to Main for the UI.
   `withContext(Dispatchers.Main)` is only entered when a UI callback is wired,
   so a null callback keeps the run off the main dispatcher entirely.
3. **Agent mode is a screen mode, not a RoutingMode.** Toggling it on disables
   the LOCAL_ONLY/AUTO/HYBRID chips — those govern the non-agent path. Keeps the
   routing enum clean and the mental model honest ("agent" = cloud orchestrates
   with lola tools; "routing" = which engine answers a plain question).
4. **Privacy holds in agent mode for free.** Cloud not ready ⇒ `BrainToolAgent`
   answers on-device (SERVE_LOCAL), never uploading; both-down ⇒ LOCAL_DOWN. The
   LOCAL_ONLY invariant from #206 extends to the user-facing path unchanged.
5. **Progress is coarse and allocation-light** — one small event per round/tool,
   not token streaming. Token streaming (SSE) is Phase C, a separate slice after
   a live Minda `stream:true` probe.

## Files

| File | Change |
|------|--------|
| `engine/AgentEvent.kt` | **New.** Coarse progress event (phase/round/tool/detail). |
| `engine/ToolCallAgent.kt` | `run` gains `onEvent: ((AgentEvent)->Unit)? = null`; emits ROUND/TOOL_CALL/TOOL_RESULT. null = no-op. |
| `brain/BrainToolAgent.kt` | `answer` gains `onEvent`; threads it through; emits SERVE_LOCAL/AGENT_DONE. |
| `runtime/LolaRuntimeController.kt` | `submitAgent(prompt, onEvent)` + `AgentRuntimeAnswer`; same lifecycle contract as `submit`. |
| `chat/LolaChatBridge.kt` | `submitAgent` (Dispatchers.Default + Main hop) + `AgentInfo` + `Ready.agent` + `onAgentEvent`. |
| `chat/LolaLiveChatScreen.kt` | Agent toggle, live progress line, AGENT provenance card, Run/Send. |
| `test/engine/ToolCallAgentTest.kt` | +3: event emission (order, args, ok), failing-tool error event, null callback byte-for-byte. |
| `test/runtime/LolaRuntimeControllerTest.kt` | +4: submitAgent delegation + trace, cloud-down no-upload, both-down LOCAL_DOWN, blank reject. |
| `test/chat/LolaChatBridgeAgentTest.kt` | **New** (Robolectric, `Dispatchers.setMain`): provenance + trace, progress events to callback, cloud-down local, blank. |
| `lola_android_agent_ui.py` | **New** source gate (21 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_agent_ui.py` | **New** pytest (real-tree pass + synthetic pass + 4 falsifications). |
| `lola.py` | `--android-agent-ui-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | `_MODULES` + `_android_agent_ui_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | module in **both** path lists + compile list + smoke step (third registration point). |

## Evidence

On the working tree (branch cut from #206 head `f89deaf`):
- **RED** — gate against a synthetic root without the wiring (and, for the
  engine/brain additions, the #206 base): the agent-UI checks fail.
- **GREEN** — `python3 lola_android_agent_ui.py` → `passed: true`, 21/21,
  `model_calls: 0`.
- **py_compile** over all `.py`: OK. **pytest** — full suite green with the new
  module. **CLI smoke** — `python lola.py --android-agent-ui-smoke` → `passed:
  true`. **stack-verify** — `android_agent_ui: true`. **workflow YAML** — parses;
  module in both path lists, the compile list, and a smoke step.
- **Kotlin behavior** — the 11 new JVM tests (3 event-emission, 4
  controller-agent, 4 Robolectric bridge incl. the `Dispatchers.Main` hop)
  execute in the Android APK CI job (no local Android SDK).

## Scope left out (later phases)

- **Phase B** — real conversation: `ChatSession` store + `LazyColumn` bubble
  list + history save/callback/resume + New session (Anam's 2026-10-04 ask).
- **Phase C** — token streaming (SSE `stream:true`) for a growing bubble, after a
  live Minda probe confirms vLLM serves it.
- Screen polish noted in the deep-dive (settings-as-Dialog, structured
  modelStatus, a11y labels) — not agent-critical.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
