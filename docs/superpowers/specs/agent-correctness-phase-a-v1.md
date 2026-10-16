# Agent-correctness Phase A — the deepdive fixes (v1)

Status: implemented (PR pending; slice: "deepdive ai agent in chat, ai
assistant, ai chat bubble" — Phase A of the numbered plan)
Trigger: two full file-by-file reads of the chat UI surface + brain/engine
agent stack on main (2f7187b), 2026-10-15. Three defects were verified
against source (not just asserted) before the fix; each is covered by a
JVM falsification test + source-gate check.

## The defects (verified, with the evidence)

**P0-1 — ANR: the plain chat path blocks the main thread.**
`LolaChatBridge.submit` called `controller.submit` directly (no dispatcher
hop) while `submitAgent` wraps its call in `withContext(Dispatchers.Default)`.
The plain path ends in the same blocking JNI inference
(`GgufLocalEngine.generate` → `JniGgufNativeBridge.nativeGenerate`, no
suspension inside). The screen's `scope.launch` is on Main → any long local
answer = ANR. The ANR rule had been applied to the agent path only.

**P0-2 — Privacy: the agent path skipped the sensitive-prompt gate.**
`submitAgent` handed `external.firstOrNull()` to `BrainToolAgent`
unconditionally; the agent's only privacy decision was
`cloud.health().ready`. A credential-shaped prompt + READY cloud + Agent ON
was uploaded — while the identical prompt in AUTO gets the controlled
`LocalPreferred` outcome (the `IntelligenceRouter` classifies; the agent
path never did). The LOCAL_ONLY-fallback half of the invariant held; the
sensitive half was silently missing.

**P1-2 — Cancel: Stop surfaced as a failure.**
The bridge's `catch (t: Throwable)` mapped a `Cancelled` (Stop, model-swap,
or screen-close) to `Failed("generation cancelled")`. The screen only
guarded the user's own `stopRequested` — a non-user cancel could overwrite a
fresh Loading state after a resend.

## The fix (Phase A — correctness, no surface/schema changes)

1. `LolaChatBridge.submit` wraps `controller.submit` in
   `withContext(Dispatchers.Default)` (mirrors `submitAgent`) — the plain
   path can no longer ANR.
2. `LolaChatBridge` catches `Cancelled` BEFORE `Throwable` in BOTH submit
   methods → `ChatBridgeState.Stopped` (P45 semantics: stop is not a
   failure).
3. `LolaRuntimeController` owns ONE `ConversationMemory` (`agentMemory`)
   and remembers user+assistant turns in both `submit` and `submitAgent`.
   The agent is constructed with that window (`BrainToolAgent(cloud, local,
   agentMemory)` — `memory` appended LAST with a default, k'-safe: every
   2-arg call site still compiles). This is the deepdive P0 ("the agent has
   no memory at all; recall returns an echo") closed for the working
   window; `recall` now returns real prior turns.
4. `submitAgent` classifies the prompt with the SAME `PrivacyClassifier`
   rules the router uses; `Sensitive` ⇒ `forceLocal` on
   `BrainToolAgent.answer` (trailing `Boolean = false` default — the
   gate-pinned `(prompt, cancellation, onEvent)` order is preserved). A
   sensitive prompt in agent mode is answered on-device and never uploaded,
   matching AUTO.
5. `onAgentEvent` is `@Volatile` (read on Default, written on Main — P2-1).

## Gate-needle relaxation (k''')

`lola_android_agent_ui.py` `controller_submit_agent`: the exact needle
`BrainToolAgent(cloud, local).answer(clean, token, onEvent)` became the
prefix pair `BrainToolAgent(cloud, local` + `.answer(clean, token, onEvent`
— the load-bearing invariants (built from the two real providers; the
gate-pinned param order) are still asserted; the synthetic fixture
unchanged and still satisfies it.

## Files
- EDIT `chat/LolaChatBridge.kt` — ANR hop, Cancelled→Stopped ×2, @Volatile.
- EDIT `runtime/LolaRuntimeController.kt` — agentMemory, remember ×2 paths,
  privacy classify + forceLocal, agent built with the window.
- EDIT `brain/BrainToolAgent.kt` — `forceLocal` trailing default.
- EDIT `tests/.../LolaChatBridgeAgentTest.kt` — +3 JVM tests (sensitive gate
  with READY cloud, the previously-untested plain path, Cancelled→Stopped).
- NEW `lola_android_agent_correctness.py` — 11 source checks (0 model calls).
- NEW `tests/test_lola_android_agent_correctness.py` — synthetic/empty/real.
- REG `lola.py` `--android-agent-correctness-smoke`, `lola_stack_verify.py`
  `_MODULES`, `toolchain-check.yml` (both path lists + compile + smoke).

## Merge-order note
#220 (on-device skill store) also touches `BrainToolAgent` (adds a trailing
`skillStore` default) and `LolaRuntimeController` (wires it) — independent
line regions, no param-order interaction (memory lands BEFORE maxRounds,
skillStore AFTER; forceLocal is the only answer() addition here). Either
merge order lands; if #220 goes first, the shared-wiring union is trivial.

## Evidence
- Gate RED on `origin/main` archive: 0/11. GREEN on working tree: 11/11.
- `lola_android_agent_ui` on the working tree: 21/21 (relaxed needle).
- Full pytest: 1564 passed / 21 skipped (new wrapper +3).
- JVM tests (3 new) ride the Android APK job.

## Next (Phase B of the plan, not built)
- Settings overlay as a Dialog (P1-1: tapping Provider mid-generation
  cancels the session and reloads the model).
- Model import/restore on Dispatchers.IO (P1-4).
- Agent system prompt + tightened tool schemas (P1-2/3 of the brain deepdive
  — the answer-quality levers).
