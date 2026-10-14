"""Minda tool/function-calling gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots that lose the tool-calling wiring, and makes
0 model calls. The JVM behavior tests (tools serialized, tool_calls parsed,
empty-content-valid, adapter pass-through) run in the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_tool_calls import run_android_tool_calls_smoke

REAL = Path(__file__).resolve().parent.parent

AI_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    data class ToolSpec(
        val name: String,
        val description: String,
        val parameters: String,
    )
    data class ToolCall(
        val id: String,
        val name: String,
        val arguments: String,
    )
    data class GenerateRequest(
        val prompt: String,
        val system: String? = null,
        val tools: List<ToolSpec> = emptyList(),
    )
    data class GenerateResult(
        val text: String,
        val provider: String,
        val local: Boolean,
        val toolCalls: List<ToolCall> = emptyList(),
    )
""")

PROVIDER_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class OpenAiCompatibleProvider {
        fun generate(request: GenerateRequest): GenerateResult {
            if (request.tools.isNotEmpty()) {
                val tools = JSONArray()
                request.tools.forEach { spec ->
                    put("type", "function")
                    put("name", spec.name)
                    put("parameters", JSONObject(spec.parameters))
                }
                payload.put("tools", tools)
            }
            val toolCalls = message.optJSONArray("tool_calls")?.let { ToolCall() } ?: emptyList()
            val arguments = fn.optString("arguments")
            if (text.isEmpty() && toolCalls.isEmpty()) throw InvalidResponse("x")
            return GenerateResult(text, id, local, toolCalls = toolCalls)
        }
    }
""")

EXTERNAL_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    data class ExternalBrainRequest(
        val prompt: String,
        val context: String,
        val tools: List<ToolSpec> = emptyList(),
    )
    data class ExternalBrainResponse(
        val text: String,
        val provider: String,
        val confidence: Double,
        val toolCalls: List<ToolCall> = emptyList(),
    )
""")

ADAPTER_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    import com.msa.lola.engine.ToolCall
    import com.msa.lola.engine.ToolSpec
    class EngineProviderAdapter {
        fun complete(request: ExternalBrainRequest): ExternalBrainResponse {
            val result = provider.generate(GenerateRequest(prompt = request.prompt, tools = request.tools))
            val text = result.text.ifBlank { "[tool-call: x(y)]" }.trim()
            return ExternalBrainResponse(text = text, provider = result.provider, confidence = 0.6, toolCalls = result.toolCalls)
        }
    }
""")

PROVIDER_T_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class OpenAiCompatibleProviderTest {
        @Test fun toolSpecsAreSerializedIntoRequestPayload() {}
        @Test fun noToolsMeansNoToolsKeyInPayload() {}
        @Test fun toolCallResponseParsesAndAllowsEmptyContent() {}
    }
""")

ADAPTER_T_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class EngineProviderAdapterTest {
        @Test fun `tools pass through to the provider request`() {}
        @Test fun `tool-call response surfaces calls and a readable text marker`() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/AIProvider.kt", AI_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt", PROVIDER_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/ExternalProvider.kt", EXTERNAL_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/EngineProviderAdapter.kt", ADAPTER_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/engine/OpenAiCompatibleProviderTest.kt", PROVIDER_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/brain/EngineProviderAdapterTest.kt", ADAPTER_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_tool_calls_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_tool_calls_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_tool_spec_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/AIProvider.kt"
    p.write_text(AI_KT.replace("data class ToolSpec(", "class ToolSpec("), encoding="utf-8")
    r = run_android_tool_calls_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["tool_spec_type"] is False


def test_provider_without_tool_call_parse_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    p.write_text(PROVIDER_KT.replace('optJSONArray("tool_calls")', 'optJSONArray("toolz")'), encoding="utf-8")
    r = run_android_tool_calls_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["provider_parses_tool_calls"] is False


def test_adapter_without_tool_passthrough_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/EngineProviderAdapter.kt"
    p.write_text(ADAPTER_KT.replace("tools = request.tools", "tools = emptyList()"), encoding="utf-8")
    r = run_android_tool_calls_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["adapter_passes_tools"] is False
