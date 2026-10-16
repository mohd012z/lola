#!/usr/bin/env python3
"""Tool registry + agent loop gate (source-level; follow-up to #203 tool-calling).

Context: #203 landed the ENGINE tool-calling contract (ToolSpec/ToolCall types,
tools[] serialization, tool_calls parsing, empty-content-valid). This slice is
the other half that makes lola actually AGENTIC: a named tool registry the model
can call and the execute-and-retry loop that runs the requested function and
feeds the result back to the model.

What is built (deterministic, stdlib/`org.json` at parse sites only, no
Android, no network):
  - engine/ToolRegistry: name -> (ToolSpec, ToolHandler) map; `specs()` for the
    request's tools[]; `execute(name, argsJson)` dispatch (unknown tool /
    handler exception -> an error ToolExecutionResult, never a throw, so the
    model can correct course); `builtIns(epochSeconds)` provides 4 deterministic
    tools (echo, add, multiply, now) as defaults/test fixtures.
  - engine/ToolCallAgent: the execute-and-retry loop. Each round sends the FULL
    message array (system + user + assistant tool-call messages + `tool` result
    messages) with the registry's specs; stops DONE on a text answer,
    MAX_ROUNDS when it exhausts the cap, CANCELLED on a Stop. Tool results are
    appended as role:"tool" messages bound by tool_call_id; a failed tool is fed
    back as an error string the MODEL retries (not blind re-calls).
  - engine/OpenAiCompatibleProvider: a verbatim `request.messages` array (the
    agent path) and the wire shapes for it — a `tool` message emits
    tool_call_id + content, an assistant message emits tool_calls[].

Deliberate scope: engine + loop + provider wire support. Wiring the agent into
the brain/UI (a "let lola call tools" mode) is a later slice.

What this gate proves deterministically (stdlib, 0 model calls):
  1. engine/ToolRegistry — ToolHandler SAM, ToolExecutionResult with ok/error,
     register/specs/has/execute dispatch, unknown-tool + handler-exception
     errors, and the 4 deterministic builtIns.
  2. engine/ToolCallAgent — the loop (maxRounds bound, DONE/MAX_ROUNDS/
     CANCELLED/TOOL_BUDGET_EXCEEDED statuses, cancellation check between rounds,
     cumulative tool-execution budget across rounds, assistant + tool result
     messages appended, executed toolCalls accumulated, transcript returned).
  3. engine/OpenAiCompatibleProvider — the verbatim messages[] path emits
     tool_call_id on `tool` messages and tool_calls on assistant messages.
  4. JVM tests exist (executed in the Android APK job — no local SDK).

Usage: python3 lola_android_tool_agent.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_tool_agent_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    registry = _read(main / "engine/ToolRegistry.kt")
    agent = _read(main / "engine/ToolCallAgent.kt")
    provider = _read(main / "engine/OpenAiCompatibleProvider.kt")
    registry_t = _read(test / "engine/ToolRegistryTest.kt")
    agent_t = _read(test / "engine/ToolCallAgentTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. ToolRegistry
    checks.append(("tool_handler_sam",
                   "fun interface ToolHandler" in registry
                   and "fun invoke(argsJson: String): String" in registry))
    checks.append(("tool_execution_result",
                   "data class ToolExecutionResult" in registry
                   and "val error: String? = null" in registry
                   and "val ok: Boolean get() = error == null" in registry))
    checks.append(("registry_dispatch",
                   "fun register(spec: ToolSpec, handler: ToolHandler)" in registry
                   and "fun specs()" in registry and "fun has(name: String)" in registry
                   and "fun execute(name: String, argsJson: String)" in registry))
    checks.append(("registry_unknown_tool_error",
                   'unknown tool' in registry))
    checks.append(("registry_handler_exception_caught",
                   '"handler exception"' in registry and "catch (e: Throwable)" in registry))
    checks.append(("registry_builtins",
                   "fun builtIns(epochSeconds: Long" in registry
                   and '"echo"' in registry and '"add"' in registry
                   and '"multiply"' in registry and '"now"' in registry))

    # 2. ToolCallAgent
    checks.append(("agent_max_rounds_bound",
                   "class ToolCallAgent(private val maxRounds: Int" in agent
                   and "require(maxRounds >= 1)" in agent))
    checks.append(("agent_tool_budget_bound",
                   "maxToolCalls" in agent
                   and "require(maxToolCalls >= 1)" in agent
                   and '"TOOL_BUDGET_EXCEEDED"' in agent))
    checks.append(("agent_statuses",
                   '"DONE"' in agent and '"MAX_ROUNDS"' in agent and '"CANCELLED"' in agent
                   and '"TOOL_BUDGET_EXCEEDED"' in agent))
    checks.append(("agent_cancellation_between_rounds",
                   "cancellation.cancelled" in agent))
    checks.append(("agent_appends_tool_result",
                   'ChatMessage("tool", exec.output, toolCallId = call.id)' in agent))
    checks.append(("agent_appends_assistant_calls",
                   'ChatMessage("assistant", lastText, toolCalls = r.toolCalls)' in agent))
    # #227: the cumulative budget accumulates one call at a time (only executed
    # calls are counted) instead of addAll-ing every requested call.
    checks.append(("agent_accumulates_calls_and_transcript",
                   "allToolCalls.add(call)" in agent
                   and "executedToolCalls" in agent
                   and "transcript = messages.toList()" in agent))
    checks.append(("registry_cancellable_execute",
                   "fun execute(name: String, argsJson: String): ToolExecutionResult" in registry
                   and "fun execute(name: String, argsJson: String, cancellation: Cancellation)" in registry
                   and "maxArgumentChars" in registry
                   and "maxOutputChars" in registry))
    checks.append(("agent_result_type",
                   "data class ToolAgentResult" in agent
                   and "val rounds: Int" in agent
                   and "val toolCalls: List<ToolCall>" in agent))

    # 3. provider verbatim messages[] path
    checks.append(("provider_uses_verbatim_messages",
                   "request.messages.isNotEmpty()" in provider
                   and "request.messages.forEach" in provider))
    checks.append(("provider_tool_message_wire",
                   'put("tool_call_id", m.toolCallId.orEmpty())' in provider))
    checks.append(("provider_assistant_tool_calls_wire",
                   'obj.put("tool_calls", tcs)' in provider))

    # 4. JVM tests exist
    checks.append(("jvm_registry_tests",
                   "class ToolRegistryTest" in registry_t
                   and "unknown tool is an error result not a throw" in registry_t
                   and "malformed arguments surface as a handler exception error" in registry_t))
    checks.append(("jvm_agent_tests",
                   "class ToolCallAgentTest" in agent_t
                   and "executes a tool then answers on the next round" in agent_t
                   and "stops at max rounds when the model keeps calling tools" in agent_t
                   and "a cancelled token stops the loop before it starts" in agent_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_tool_agent",
        "phase": "tool-agent",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_tool_agent_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
