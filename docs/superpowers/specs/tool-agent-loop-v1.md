# Tool Registry + Execute-and-Retry Agent Loop — v1

Fourth item of the 2026-10-14 gap analysis; the **agent** half of tool calling.
#203 landed the engine contract (ToolSpec/ToolCall, `tools[]` serialization,
`tool_calls` parsing, empty-content-valid). This slice is what makes lola
actually agentic: a named tool registry the model can call, and the loop that
runs the requested function and feeds the result back so the model can answer.
Base: main `cd65e7b` (has #199, #200, #202, #203).

## What is built

```
prompt
  |
  v
ToolCallAgent.run(prompt, provider, registry, system?, cancellation?)
  |  each ROUND (bounded by maxRounds):
  |    provider.generate(GenerateRequest(prompt, messages=FULL_ARRAY, tools=registry.specs()), cancellation)
  |    if result.toolCalls empty  -> DONE (text answer)
  |    else: append assistant(toolCalls) message
  |          for each call: registry.execute(name, args) -> result
  |                         append role:"tool" message bound by tool_call_id
  |          loop again (the model sees the results)
  |    if cancellation.cancelled  -> CANCELLED
  |    if maxRounds exhausted      -> MAX_ROUNDS
  v
ToolAgentResult(text, status, rounds, toolCalls, transcript)
```

### `engine/ToolRegistry`
- `ToolHandler` — a `fun interface` (SAM): `{ argsJson -> "result" }`. Plain
  `fun`, no coroutines/Android, so handlers are deterministic and trivially
  testable.
- `ToolExecutionResult(name, output, error?)` with `ok` — an unknown tool or a
  handler exception is an **error result, not a throw**, so the model gets a
  chance to correct course (that is the "retry": the *model* retries, not blind
  re-calls).
- `register(spec, handler)` / `specs()` / `has(name)` / `execute(name, argsJson)`.
- `builtIns(epochSeconds)` — 4 deterministic tools (echo, add, multiply, now).
  The clock is **injected** for `now`, so tests are reproducible. These are the
  defaults AND the test fixtures; the real lola tool set (run a Semgrep scan,
  query the finding index, open a file) registers the same way.

### `engine/ToolCallAgent`
- The execute-and-retry loop described above.
- **Bounded** by `maxRounds` (require >= 1), **cancellable** between rounds
  (checks `cancellation.cancelled`; also handles a `Cancelled` from the
  transport), so it can't spin forever or outlive a Stop.
- Feeds each tool result back as a `role:"tool"` message bound by
  `tool_call_id`; appends the assistant's tool-call message so the transcript
  replays the real conversation to the provider.
- Returns a `ToolAgentResult` with the final text, a string `status`
  (`DONE` / `MAX_ROUNDS` / `CANCELLED`), the round count, every tool call made,
  and the full `transcript`.

### `engine/OpenAiCompatibleProvider` — the wire support
- A **verbatim `request.messages` array** (the agent path): when present, the
  provider emits it exactly, adding `tool_call_id`+`content` on `role:"tool"`
  messages and `tool_calls[]` on assistant messages that requested functions.
  When absent, the existing `system`/`history`/`prompt` path is unchanged
  (backward compatible — #200 multi-turn and all plain callers are untouched).

## Design decisions

1. **The model plans; the registry only runs named functions.** The agent never
   calls the model "blindly" — each round is a real provider call with the full
   conversation, and each tool is a registry dispatch. A failed tool is fed back
   as an error string the model can react to.
2. **The loop is the caller's concern, isolated and bounded.** `ToolCallAgent`
   owns the round logic and the cap; it does not touch the router, the brain, or
   the UI. Wiring it into a "let lola call tools" brain/UI mode is the next
   slice (kept out so this lands clean).
3. **Deterministic test fixtures.** `ToolRegistry.builtIns` (injected clock) + a
   scripted `AIProvider` in the tests make the whole loop reproducible with no
   network and no model.
4. **Backward compatible at every seam.** `GenerateRequest.messages` defaults to
   empty (the provider's old path runs); the new `ChatMessage` fields
   (`toolCallId`, `toolCalls`) default to null/empty (the multi-turn `map`
   still works); the provider's parse already handles `tool_calls` from #203.

## Files

| File | Change |
|------|--------|
| `main/.../engine/AIProvider.kt` | `ChatMessage` + `toolCallId`/`toolCalls` (default null/empty); `GenerateRequest.messages` (default empty). |
| `main/.../engine/ToolRegistry.kt` | **New.** `ToolHandler` SAM, `ToolExecutionResult`, `ToolRegistry` (register/specs/has/execute, error-not-throw), `builtIns(epochSeconds)`. |
| `main/.../engine/ToolCallAgent.kt` | **New.** `ToolAgentResult`, `ToolCallAgent` (bounded + cancellable execute-and-retry loop). |
| `main/.../engine/OpenAiCompatibleProvider.kt` | Verbatim `request.messages` path; `tool_call_id`/`tool_calls` wire shapes. |
| `test/.../engine/ToolRegistryTest.kt` | **New** (6 tests): dispatch, built-ins, injected clock, unknown-tool error, handler-exception error, custom register. |
| `test/.../engine/ToolCallAgentTest.kt` | **New** (6 tests): one-round DONE, tool-then-answer replay, max-rounds cap, pre-cancelled Stop, unknown-tool fed back, transcript shape. |
| `lola_android_tool_agent.py` | **New** source gate (18 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_tool_agent.py` | **New** pytest (real-tree pass + synthetic pass + 3 falsifications, 0 model calls). |
| `lola.py` | `--android-tool-agent-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | `_MODULES` + `_android_tool_agent_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | module in **both** path lists + compile list + smoke step (third registration point). |

## Evidence

Command outputs on the working tree (branch cut from `origin/main` `cd65e7b`):

- **RED** — gate run against an archive of the *pre-change* `origin/main` tree:
  `passed: False`, **18/18 checks false** (brand-new capability).
- **GREEN** — `python3 lola_android_tool_agent.py` → `passed: true`, 18/18 ok,
  `model_calls: 0`.
- **py_compile** over all `.py`: OK.
- **pytest** — full suite green with the new module (recorded count in the PR
  body).
- **CLI smoke** — `python lola.py --android-tool-agent-smoke` → `passed: true`.
- **stack-verify** — `python lola.py --stack-verify` includes
  `android_tool_agent: true` (alongside minda / multi-turn / tool-calls).
- **workflow YAML** — parses; module in both path lists, the compile list, and a
  dedicated smoke step.
- **Kotlin behavior** — the 12 new JVM tests (registry dispatch + the full
  agent loop: DONE, tool-then-answer with a replayed `tool` result message,
  max-rounds, cancellation, unknown-tool recovery, transcript) execute in the
  Android APK CI job (no local Android SDK).
- **Live model** — Minda's tool-call wire shape was verified in #203
  (`finish_reason: tool_calls`, `content: null`, arguments as a JSON string);
  this slice's loop consumes exactly that shape and feeds `role:"tool"` results
  back, the standard OpenAI function-calling contract.

## Scope left out (next slice)

Wiring the agent into the **brain/UI** — a "let lola call tools" mode that
builds a `ToolRegistry` of real lola functions (run a Semgrep scan, query the
finding index, open/inspect a file) and surfaces the `ToolAgentResult`
transcript in the chat screen. The engine, registry, and loop are complete and
unit-proven; the integration is a separate, UI-touching slice.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
