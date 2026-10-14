# Multi-turn `messages[]` for the Cloud Provider — v1

Follow-up to **P42** (provider factory + injection), **P43/P45** (state machine,
cancellation), and the **Minda default prefill** (PR #199, merged to main
`8eeee599`). Second item of the 2026-10-14 gap analysis.

## What this closes

Every lola cloud call sent a **single user message**. History did exist —
`ConversationMemory` retained up to 12 structured `ConversationTurn(role,
content)` pairs — but `contextFor()` collapsed the whole thing into one string
blob that became the `system` message, and the current prompt was the only `user`
message. So the model (Minda / Qwen 27B) never saw a real conversation: prior
turns were prose in the system slot, and the runtime/chat path
(`LolaRuntimeController`) sent no history at all. That blocks coherent follow-ups
and is the prerequisite for the later **tool-calling** slice.

This phase makes the provider send a REAL `messages[]` array:

```
[ system? ] + [ each retained turn as its own role/content entry ] + [ user(prompt) ]
```

## The path (and what each piece does)

```
ConversationMemory.historyFor(prompt)        -> List<ConversationTurn>  (the retained turns, current prompt NOT folded in)
        |
        v
BrainOrchestrator.answer(...)                -> ExternalBrainRequest(prompt, context, history)
        |                                        (context = string blob, still feeds the LOCAL path)
        v
EngineProviderAdapter.complete(...)          -> GenerateRequest(prompt, system, history)
        |                                        history: ConversationTurn -> ChatMessage
        |                                        system: context ONLY when history empty (no double-send)
        v
OpenAiCompatibleProvider.generate(...)       -> JSON messages[] = [system?] + history + user(prompt)
```

## Design decisions

1. **Backward compatible (the load-bearing fact).** `GenerateRequest.history`
   and `ExternalBrainRequest.history` default to `emptyList()`. Every existing
   caller — the runtime controller, `ProviderProbe`, `IntelligenceRouter`'s HYBRID
   advisory, all ~25 `GenerateRequest(...)` construction sites — passes nothing,
   so the provider emits **exactly** the pre-multi-turn shape `[system?] +
   user(prompt)`. No existing behavior or test changes.

2. **No double-send.** When structured history is present, the adapter does NOT
   also send the string `context` as `system` — the conversation would otherwise
   be transmitted twice (once as prose-system, once as real messages). With
   history empty, `system=context` is preserved so the legacy call path is
   unchanged. The string `context` is **not** removed because the LOCAL brain
   path (`local.complete(context)`) still consumes it.

3. **The current prompt is not in the history.** `historyFor()` returns only the
   *retained* prior turns; the prompt travels as the request's `prompt` and
   becomes the final `user` message. This avoids the self-echo where the model
   would see its incoming question twice.

4. **The brain is the first real consumer.** The runtime/chat path gets multi-turn
   in a later phase (it must source history from a persisted session store —
   `ConversationMemory` persistence is a separate gap item). Wiring the brain
   seam now proves the contract end-to-end (memory → orchestrator → adapter →
   provider) without touching the controller.

## Files

| File | Change |
|------|--------|
| `main/.../engine/AIProvider.kt` | **New** `ChatMessage(role, content)`; `GenerateRequest` gains `history: List<ChatMessage> = emptyList()`. |
| `main/.../engine/OpenAiCompatibleProvider.kt` | Emits each `request.history` turn as its own `messages[]` entry; prompt stays the final user message. |
| `main/.../brain/ExternalProvider.kt` | `ExternalBrainRequest` gains `history: List<ConversationTurn> = emptyList()`. |
| `main/.../brain/ConversationMemory.kt` | **New** `historyFor(prompt)` — structured retained turns (current prompt excluded). |
| `main/.../brain/BrainOrchestrator.kt` | Passes `memory.historyFor(prompt)` to the external request. |
| `main/.../brain/EngineProviderAdapter.kt` | Maps `history` onto `GenerateRequest.history`; suppresses `system=context` when history present. |
| `test/.../engine/OpenAiCompatibleProviderTest.kt` | +2 tests: `multiTurnHistoryBecomesMessagesArray` (4-entry ordered array), `emptyHistoryPreservesLegacyTwoMessageShape`. |
| `test/.../brain/EngineProviderAdapterTest.kt` | +2 tests: history maps to messages & suppresses legacy system; empty history → system=context. |
| `lola_android_multi_turn.py` | **New** source gate (11 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_multi_turn.py` | **New** pytest (real-tree pass + synthetic pass + 3 falsifications, 0 model calls). |
| `lola.py` | `--android-multi-turn-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | `_MODULES` + `_android_multi_turn_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | module in **both** path lists + compile list + smoke step (third registration point). |

## Evidence

Command outputs on the working tree (branch cut from `origin/main` `8eeee599`):

- **RED** — gate run against an archive of the *pre-change* `origin/main` tree:
  `passed: False`, 10/11 checks false. The one `true` is
  `provider_prompt_is_final_user` — main already emits the prompt as the user
  message (a pre-existing fact the gate pins, not a regression it fixes).
- **GREEN** — `python3 lola_android_multi_turn.py` → `passed: true`, 11/11 ok,
  `model_calls: 0`.
- **pytest** — new module 5/5 pass; full suite green with the new tests
  (recorded count in the PR body).
- **CLI smoke** — `python lola.py --android-multi-turn-smoke` → `passed: true`.
- **stack-verify** — `python lola.py --stack-verify` includes
  `android_multi_turn: true`.
- **workflow YAML** — parses; module in both `on.push`/`on.pull_request` path
  lists, the compile list, and a dedicated smoke step.
- **Kotlin behavior** — the 4 new JVM tests (messages[] order, legacy shape,
  adapter no-double-send, adapter legacy fallback) execute in the Android APK
  CI job (no local Android SDK).

## Scope left out (deliberate)

Runtime/chat path multi-turn (needs a persisted session store — the
`ConversationMemory` DataStore-persistence gap item), SSE streaming, tool/
function calling, the 128 KiB body-cap raise, vision, and embeddings. This PR
does only the engine+brain multi-turn contract so it lands clean, backward
compatible, and reversible.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
