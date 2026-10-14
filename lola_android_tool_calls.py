#!/usr/bin/env python3
"""Minda tool/function-calling gate (source-level; follow-up to P42 + multi-turn).

Context: the 2026-10-14 gap analysis item #3. lola's provider could only do
plain text chat — no `tools` in the request, and (worse) it THREW
`InvalidResponse("response has empty content")` on any answer whose `content`
was empty. A tool-call answer has `content: null` BY DESIGN (verified live
against Minda 2026-10-15: `finish_reason: tool_calls`, `content: null`,
`tool_calls[0].function.arguments` = a JSON string), so lola could not do tool
calling at all without fixing that.

This phase adds the ENGINE tool-calling contract:
  - `ToolSpec(name, description, parameters)` + `ToolCall(id, name, arguments)`.
  - `GenerateRequest.tools` / `GenerateResult.toolCalls` (both default empty).
  - The provider serializes `tools` into the request (only when non-empty — a
    bare chat request must not send an empty array) and parses `tool_calls`
    from the response; an answer with empty content but a tool call is VALID
    (only empty-content AND no-tool-call is an InvalidResponse).
  - The brain seam threads it through: `ExternalBrainRequest.tools` ->
    `EngineProviderAdapter` -> `GenerateRequest.tools`, and
    `GenerateResult.toolCalls` -> `ExternalBrainResponse.toolCalls` (with a
    readable text marker so the non-blank-text brain contract holds for a pure
    tool-call answer).

Deliberate scope: the ENGINE + brain-seam contract only (mirrors how multi-turn
landed as a foundation). The tool REGISTRY (named lola functions the model can
call) and the execute-and-retry AGENT LOOP are the next slice.

What this gate proves deterministically (stdlib, 0 model calls):
  1. engine/AIProvider — ToolSpec + ToolCall types; GenerateRequest.tools and
     GenerateResult.toolCalls default to empty.
  2. engine/OpenAiCompatibleProvider — tools serialized into the payload (and
     only when non-empty); tool_calls parsed; empty content is valid when a
     tool call is present.
  3. brain/ExternalProvider — ExternalBrainRequest.tools + ExternalBrainResponse.toolCalls.
  4. brain/EngineProviderAdapter — passes request.tools to the provider and
     returns result.toolCalls (with the text-marker fallback).
  5. JVM tests exist (executed in the Android APK job — no local SDK).

Usage: python3 lola_android_tool_calls.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_tool_calls_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    ai = _read(main / "engine/AIProvider.kt")
    provider = _read(main / "engine/OpenAiCompatibleProvider.kt")
    external = _read(main / "brain/ExternalProvider.kt")
    adapter = _read(main / "brain/EngineProviderAdapter.kt")
    provider_t = _read(test / "engine/OpenAiCompatibleProviderTest.kt")
    adapter_t = _read(test / "brain/EngineProviderAdapterTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. engine contract types
    checks.append(("tool_spec_type",
                   re.search(r"^\s*data class ToolSpec\(", ai, re.M) is not None
                   and "parameters: String" in ai))
    checks.append(("tool_call_type",
                   re.search(r"^\s*data class ToolCall\(", ai, re.M) is not None
                   and "val arguments: String" in ai))
    checks.append(("generate_request_has_tools",
                   re.search(r"tools:\s*List<ToolSpec>\s*=\s*emptyList\(\)", ai) is not None))
    checks.append(("generate_result_has_toolcalls",
                   re.search(r"toolCalls:\s*List<ToolCall>\s*=\s*emptyList\(\)", ai) is not None))

    # 2. provider: serialize tools (only when non-empty), parse tool_calls,
    #    allow empty content when a tool call is present
    checks.append(("provider_serializes_tools",
                   'payload.put("tools", tools)' in provider
                   and '"type", "function"' in provider
                   and "JSONObject(spec.parameters)" in provider))
    checks.append(("provider_tools_only_when_nonempty",
                   "request.tools.isNotEmpty()" in provider))
    checks.append(("provider_parses_tool_calls",
                   'optJSONArray("tool_calls")' in provider
                   and "ToolCall(" in provider
                   and 'optString("arguments")' in provider))
    checks.append(("provider_empty_content_ok_with_tool_call",
                   "text.isEmpty() && toolCalls.isEmpty()" in provider))

    # 3. brain request/response carry tools / toolCalls
    checks.append(("external_request_has_tools",
                   re.search(r"tools:\s*List<ToolSpec>\s*=\s*emptyList\(\)", external) is not None))
    checks.append(("external_response_has_toolcalls",
                   re.search(r"toolCalls:\s*List<ToolCall>\s*=\s*emptyList\(\)", external) is not None))

    # 4. adapter threads both directions
    checks.append(("adapter_passes_tools",
                   "tools = request.tools" in adapter))
    checks.append(("adapter_returns_toolcalls",
                   "toolCalls = result.toolCalls" in adapter))
    checks.append(("adapter_text_marker_for_tool_call",
                   'result.text.ifBlank' in adapter and "[tool-call:" in adapter))

    # 5. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_provider_tool_tests",
                   "toolSpecsAreSerializedIntoRequestPayload" in provider_t
                   and "noToolsMeansNoToolsKeyInPayload" in provider_t
                   and "toolCallResponseParsesAndAllowsEmptyContent" in provider_t))
    checks.append(("jvm_adapter_tool_tests",
                   "tools pass through to the provider request" in adapter_t
                   and "tool-call response surfaces calls and a readable text marker" in adapter_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_tool_calls",
        "phase": "tool-calls",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_tool_calls_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
