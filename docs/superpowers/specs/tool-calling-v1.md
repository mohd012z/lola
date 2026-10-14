# Tool / Function Calling (Engine Contract) — v1

Third item of the 2026-10-14 gap analysis; follow-up to **P42** (provider
factory), the **Minda default** (PR #199), and **multi-turn** (PR #200), all on
main `f67a3f9`.

## What this closes

lola's provider could only do **plain text chat**. Two problems:
1. No `tools` field — the model was never told what functions it could call.
2. **A latent bug:** the provider threw `InvalidResponse("response has empty
   content")` whenever `content` was empty. A tool-call answer has
   `content: null` **by design** (verified live against Minda 2026-10-15:
   `finish_reason: tool_calls`, `content: null`,
   `tool_calls[0].function.arguments = "{\"a\":27,\"b\":43}"`). So lola could
   not do tool calling at all without fixing that.

This phase adds the **engine tool-calling contract** — the foundation, mirroring
how multi-turn landed — so the model can request function calls and lola can
parse them. The **tool registry** (named lola functions the model can invoke)
and the **execute-and-retry agent loop** are the next slice.

## Live evidence (Minda, 2026-10-15)

```
POST /v1/chat/completions  model=llm_model_fp8
messages=[user "What is 27 times 43? Use the multiply tool."]
tools=[{type:function, function:{name:multiply, description:..., parameters:{...}}}]
→ finish_reason: tool_calls
  content: null
  tool_calls: [{id:chatcmpl-tool-…, type:function,
                function:{name:"multiply", arguments:"{\"a\":27,\"b\":43}"}}]
  usage: prompt 293 / completion 38
```
So Minda's Qwen 27B supports standard OpenAI function calling; the engine
contract here maps to that exact shape.

## Design decisions

1. **Engine types, stdlib/`org.json`-free at the type level.**
   `ToolSpec(name, description, parameters: String)` (the JSON-Schema is a
   string — the caller owns the schema) and `ToolCall(id, name, arguments:
   String)` (the raw JSON string, parsed by the caller). `GenerateRequest.tools`
   and `GenerateResult.toolCalls` both default to `emptyList()`.

2. **Backward compatible (the load-bearing fact).** Every existing caller passes
   no `tools`, so the provider emits **exactly** the pre-change payload (no
   `tools` key at all — see decision 3) and `toolCalls` is empty. No existing
   test changes.

3. **No empty `tools` array.** The provider only adds `tools` when
   `request.tools.isNotEmpty()`. A bare chat request must not send
   `"tools": []` — some endpoints reject it, and it costs tokens.

4. **Empty content is valid when a tool call is present.** The provider returns
   `GenerateResult(text, …, toolCalls)` where `text` may be empty *iff*
   `toolCalls` is non-empty. Only empty-content **and** no-tool-call is an
   `InvalidResponse` (the message now says "…and no tool calls"). This is the
   bug fix that makes tool calling possible.

5. **Brain seam threads both directions, contract preserved.**
   `ExternalBrainRequest.tools` → `GenerateRequest.tools`, and
   `GenerateResult.toolCalls` → `ExternalBrainResponse.toolCalls`. Because
   `ExternalBrainResponse` requires non-blank `text`, a *pure* tool-call answer
   gets a readable marker (`[tool-call: name(args)]`) so the brain/orchestrator
   contract holds; the raw calls remain in `toolCalls` for the caller. The brain
   is the first consumer (as with multi-turn); the runtime/chat path is later.

## The path

```
ExternalBrainRequest.tools (List<ToolSpec>)
        |
        v
EngineProviderAdapter.complete  ->  GenerateRequest(prompt, system, history, tools)
        |
        v
OpenAiCompatibleProvider.generate
        |   payload.tools  (only if non-empty)
        v
POST /chat/completions  ->  choices[0].message { content, tool_calls[] }
        |   parse tool_calls -> List<ToolCall>  (content may be empty)
        v
GenerateResult(text, …, toolCalls)
        |
        v
ExternalBrainResponse(text, provider, confidence, toolCalls)
```

## Files

| File | Change |
|------|--------|
| `main/.../engine/AIProvider.kt` | **New** `ToolSpec`, `ToolCall`; `GenerateRequest.tools`, `GenerateResult.toolCalls` (both default empty). |
| `main/.../engine/OpenAiCompatibleProvider.kt` | Serialize `tools` (when non-empty) into the payload; parse `tool_calls`; empty-content valid when a tool call is present. |
| `main/.../brain/ExternalProvider.kt` | `ExternalBrainRequest.tools`, `ExternalBrainResponse.toolCalls` (default empty). |
| `main/.../brain/EngineProviderAdapter.kt` | Pass `request.tools` to the provider; return `result.toolCalls`; text-marker fallback for a pure tool-call answer. |
| `test/.../engine/OpenAiCompatibleProviderTest.kt` | +5 JVM tests: tools serialized (params as object), no-tools → no key, tool-call parses with empty content, plain text → no calls, empty-content-with-no-calls → InvalidResponse. |
| `test/.../brain/EngineProviderAdapterTest.kt` | +3 JVM tests: tools pass-through, tool-call response surfaces calls + marker, no-tools → empty list. |
| `lola_android_tool_calls.py` | **New** source gate (15 checks, stdlib, 0 model calls). |
| `tests/test_lola_android_tool_calls.py` | **New** pytest (real-tree pass + synthetic pass + 3 falsifications, 0 model calls). |
| `lola.py` | `--android-tool-calls-smoke` flag + handler (third registration point). |
| `lola_stack_verify.py` | `_MODULES` + `_android_tool_calls_ok()` stage (third registration point). |
| `.github/workflows/toolchain-check.yml` | module in **both** path lists + compile list + smoke step (third registration point). |

## Evidence

Command outputs on the working tree (branch cut from `origin/main` `f67a3f9`):

- **RED** — gate run against an archive of the *pre-change* `origin/main` tree:
  `passed: False`, **15/15 checks false** (a brand-new capability — nothing
  existed on main).
- **GREEN** — `python3 lola_android_tool_calls.py` → `passed: true`, 15/15 ok,
  `model_calls: 0`.
- **py_compile** over all `.py`: OK.
- **pytest** — full suite green with the new module (recorded count in the PR
  body).
- **CLI smoke** — `python lola.py --android-tool-calls-smoke` → `passed: true`.
- **stack-verify** — `python lola.py --stack-verify` includes
  `android_tool_calls: true`.
- **workflow YAML** — parses; module in both path lists, the compile list, and a
  dedicated smoke step.
- **Kotlin behavior** — the 8 new JVM tests execute in the Android APK CI job
  (no local Android SDK); the tool-call response test uses the exact Minda wire
  shape from the live probe above.

## Scope left out (next slice)

The **tool registry** — named lola functions (e.g. run a Semgrep scan, query the
finding index, open a file) exposed as `ToolSpec`s with real handlers — and the
**execute-and-retry agent loop** (call the model with tools → run the requested
function → feed the result back as a `tool` message → let the model answer).
This PR is deliberately the engine + brain-seam contract only, so it lands clean,
backward compatible, and reversible.

## Merge authority

Merge/close is **Fatah's call**. Requested by Anam.
