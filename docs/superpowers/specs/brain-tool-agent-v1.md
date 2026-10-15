# Brain Tool-Agent (Real Lola Tools) — v1

Fifth item of the 2026-10-14 gap analysis; the piece that makes lola an actual
**chat agent**. #205 landed the generic `ToolRegistry` + `ToolCallAgent` in the
engine; this slice wires them into lola's **brain** with REAL lola capabilities.
Base: main `49f64b2` (has #199, #200, #202, #203, #205).

## What is built

The cloud model **plans** and lola's own capabilities **execute** — the
"cloud plans, local executes" shape that keeps lola's privacy stance even when
the cloud is orchestrating.

### `brain/LolaToolRegistry`
Registers lola's real tools (instead of #205's demo `builtIns`):
- **`local_answer`** — ask the **on-device (offline GGUF) engine** to answer or
  compute. The cloud delegates heavy reasoning to the device; the result goes
  back to the cloud. Bridges the suspend engine with `runBlocking` (the
  `EngineProviderAdapter` pattern). If the engine isn't loaded/ready or the
  question is empty, it returns a short **result** (not a throw) so the model
  can react.
- **`recall`** — recall the current bounded [ConversationMemory] (the prior
  turns the brain already owns).

### `brain/BrainToolAgent`
Runs the #205 `ToolCallAgent` with those tools and lola's `LocalEngine`. Returns
a `BrainToolAnswer(text, via, status, rounds, toolCalls)`:
- **`via: "cloud"`** — the injected cloud provider orchestrated the answer
  (status `DONE` / `MAX_ROUNDS` / `CANCELLED` from the loop).
- **`via: "local"`** — the LOCAL_ONLY path (see below).

**The privacy invariant (the load-bearing fact):** when the cloud provider is
**not ready**, the prompt is answered **on-device and never uploaded**
(`via:"local"`, status `DONE`). If both are down, it's a controlled
`LOCAL_DOWN` — **not a crash and not a silent cloud upload**. This mirrors the
`IntelligenceRouter` `LOCAL_ONLY` / `LocalPreferred` behavior from P40–P44. A
pre-cancelled `Cancellation` stops the run (status `CANCELLED`, 0 rounds).

## The path

```
BrainToolAgent.answer(prompt, cancellation?)
  |
  +-- cloud.health().ready?
  |     NO  -> local.health().ready?  NO -> BrainToolAnswer(via=local, status=LOCAL_DOWN)
  |                                   YES -> local.generate(prompt)  -> BrainToolAnswer(via=local, status=DONE)
  |                                          (prompt NEVER uploaded — LOCAL_ONLY invariant)
  |
  +-- YES -> ToolCallAgent(maxRounds).run(prompt, cloud, LolaToolRegistry(local, memory).build())
              |  each round: cloud.generate(messages, tools=[local_answer, recall])
              |  tool call local_answer -> runBlocking{ local.generate(q) } -> tool result
              |  tool call recall       -> memory.contextFor(hint)          -> tool result
              |  until text answer (DONE) / cap (MAX_ROUNDS) / Stop (CANCELLED)
              v
            BrainToolAnswer(via=cloud, status, rounds, toolCalls)
```

## Design decisions

1. **The cloud plans; lola executes.** The agent is not a new inference path —
   it reuses the #205 loop and feeds it lola's real tools. The on-device engine
   is a *tool*, so the heavy reasoning can stay on the device even under cloud
   orchestration, and the cloud only ever sees the user's prompt + tool results.
2. **LOCAL_ONLY privacy is preserved at the orchestration layer.** A not-ready
   cloud means the prompt never goes up — this is the same invariant the router
   enforces, now extended to the agent path. A teammate's "merge it" / a flaky
   endpoint cannot become a silent data leak.
3. **`runBlocking` is acceptable here.** Handlers are plain `fun` (the
   `ToolHandler` SAM); `local_answer` bridges the suspend engine with
   `runBlocking`, exactly as `EngineProviderAdapter.complete` already does. It
   runs on the request thread, not the main thread, so it is safe.
4. **Deterministic + testable.** Fake `LocalEngine` + scripted `AIProvider` in
   the JVM tests make the whole brain→loop→local round-trip reproducible with no
   network and no model.

## Files

| File | Change |
|------|--------|
| `main/.../brain/LolaToolRegistry.kt` | **New.** Registers `local_answer` (→ on-device GGUF engine, `runBlocking` bridge, not-ready/empty as a result) + `recall` (→ `ConversationMemory`). |
| `main/.../brain/BrainToolAgent.kt` | **New.** `BrainToolAnswer`; runs the #205 `ToolCallAgent` with the lola registry; LOCAL_ONLY no-upload fallback; `LOCAL_DOWN`; `CANCELLED`. |
| `test/.../brain/LolaToolRegistryTest.kt` | **New** (5 tests): exposes both tools, local_answer delegates, not-ready result, empty-question result, recall. |
| `test/.../brain/BrainToolAgentTest.kt` | **New** (5 tests): cloud delegates to on-device engine (end-to-end), cloud plain answer, cloud-down never uploads, both-down LOCAL_DOWN, pre-cancelled Stop. |
| `lola_android_brain_tool_agent.py` | **New** source gate (12 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_brain_tool_agent.py` | **New** pytest (real-tree pass + synthetic pass + 3 falsifications, 0 model calls). |
| `lola.py` | `--android-brain-tool-agent-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | `_MODULES` + `_android_brain_tool_agent_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | module in **both** path lists + compile list + smoke step (third registration point). |

## Evidence

Command outputs on the working tree (branch cut from `origin/main` `49f64b2`):

- **RED** — gate run against an archive of the *pre-change* `origin/main` tree:
  `passed: False`, **12/12 checks false** (brand-new capability).
- **GREEN** — `python3 lola_android_brain_tool_agent.py` → `passed: true`,
  12/12 ok, `model_calls: 0`.
- **py_compile** over all `.py`: OK.
- **pytest** — full suite green with the new module (recorded count in the PR
  body).
- **CLI smoke** — `python lola.py --android-brain-tool-agent-smoke` →
  `passed: true`.
- **stack-verify** — `python lola.py --stack-verify` includes
  `android_brain_tool_agent: true` (alongside minda / multi-turn / tool-calls /
  tool-agent).
- **workflow YAML** — parses; module in both path lists, the compile list, and a
  dedicated smoke step.
- **Kotlin behavior** — the 10 new JVM tests (registry delegation/recall + the
  end-to-end cloud→local round-trip + LOCAL_ONLY no-upload + LOCAL_DOWN +
  cancellation) execute in the Android APK CI job (no local Android SDK).

## Scope left out (next slice)

Wiring `BrainToolAgent` into the **chat UI** — a "let lola call tools" mode in
`LolaLiveChatScreen` / the runtime controller that constructs a `BrainToolAgent`
(cloud provider + `GgufLocalEngine` + the screen's `ConversationMemory`) and
surfaces the `BrainToolAnswer` (final text + which tools ran + rounds) in the
chat transcript. The brain, tools, and orchestration are complete and unit-proven;
the UI wiring is a separate, screen-touching slice.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
