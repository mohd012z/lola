"""Tool registry + agent loop gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots that lose the agent wiring, and makes 0 model
calls. The JVM behavior tests (registry dispatch, the execute-and-retry loop,
cancellation, max-rounds) run in the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_tool_agent import run_android_tool_agent_smoke

REAL = Path(__file__).resolve().parent.parent

REGISTRY_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    fun interface ToolHandler {
        fun invoke(argsJson: String): String
    }
    data class ToolExecutionResult(
        val name: String,
        val output: String,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null
    }
    class ToolRegistry {
        fun register(spec: ToolSpec, handler: ToolHandler): ToolRegistry = this
        fun specs(): List<ToolSpec> = emptyList()
        fun has(name: String): Boolean = false
        fun execute(name: String, argsJson: String): ToolExecutionResult =
            execute(name, argsJson, Cancellation.NONE)
        fun execute(name: String, argsJson: String, cancellation: Cancellation): ToolExecutionResult {
            if (cancellation.cancelled) throw Cancelled("tool execution stopped")
            val handler = handlers[name] ?: return ToolExecutionResult(name, "unknown tool: $name", "unknown tool")
            if (argsJson.length > maxArgumentChars) {
                return ToolExecutionResult(name, "tool arguments exceed limit", "arguments too large")
            }
            val raw = try { handler.invoke(argsJson, cancellation) }
                catch (e: Throwable) { return ToolExecutionResult(name, "x", "handler exception") }
            return if (raw.length > maxOutputChars) {
                ToolExecutionResult(name, "tool output exceeds limit", "output too large")
            } else ToolExecutionResult(name, raw)
        }
        companion object {
            const val maxArgumentChars = 16_000
            const val maxOutputChars = 12_000
            fun builtIns(epochSeconds: Long = 0L): ToolRegistry = ToolRegistry()
                .register(ToolSpec("echo", "e", "{}"), ToolHandler { JSONObject(it).optString("text", "") })
                .register(ToolSpec("add", "a", "{}"), ToolHandler { "" })
                .register(ToolSpec("multiply", "m", "{}"), ToolHandler { "" })
                .register(ToolSpec("now", "n", "{}"), ToolHandler { epochSeconds.toString() })
        }
    }
""")

AGENT_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    data class ToolAgentResult(
        val text: String,
        val status: String,
        val rounds: Int,
        val toolCalls: List<ToolCall>,
        val transcript: List<ChatMessage>,
    )
    class ToolCallAgent(private val maxRounds: Int = 8, private val maxToolCalls: Int = 32) {
        init { require(maxRounds >= 1) { "maxRounds must be >= 1" }; require(maxToolCalls >= 1) { "maxToolCalls must be >= 1" } }
        suspend fun run(prompt: String, provider: AIProvider, registry: ToolRegistry, cancellation: Cancellation = Cancellation.NONE): ToolAgentResult {
            val messages = mutableListOf<ChatMessage>()
            val allToolCalls = mutableListOf<ToolCall>()
            var lastText = ""
            var status = "DONE"
            var rounds = 0
            var executedToolCalls = 0
            for (round in 1..maxRounds) {
                if (cancellation.cancelled) { status = "CANCELLED"; break }
                val r = provider.generate(GenerateRequest(prompt = prompt, messages = messages.toList(), tools = registry.specs()), cancellation)
                rounds = round
                lastText = r.text
                if (r.toolCalls.isEmpty()) { status = "DONE"; messages.add(ChatMessage("assistant", lastText)); break }
                messages.add(ChatMessage("assistant", lastText, toolCalls = r.toolCalls))
                for (call in r.toolCalls) {
                    if (executedToolCalls >= maxToolCalls) { status = "TOOL_BUDGET_EXCEEDED"; break }
                    executedToolCalls++
                    allToolCalls.add(call)
                    val exec = registry.execute(call.name, call.arguments, cancellation)
                    messages.add(ChatMessage("tool", exec.output, toolCallId = call.id))
                }
                if (status == "CANCELLED" || status == "TOOL_BUDGET_EXCEEDED") break
                if (round == maxRounds) { status = "MAX_ROUNDS" }
            }
            return ToolAgentResult(text = lastText, status = status, rounds = rounds, toolCalls = allToolCalls, transcript = messages.toList())
        }
    }
""")

PROVIDER_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class OpenAiCompatibleProvider {
        fun generate(request: GenerateRequest): GenerateResult {
            if (request.messages.isNotEmpty()) {
                request.messages.forEach { m ->
                    if (m.role == "tool") { obj.put("tool_call_id", m.toolCallId.orEmpty()) }
                    else { if (m.toolCalls.isNotEmpty()) { obj.put("tool_calls", tcs) } }
                }
            }
            return GenerateResult("", id, false, toolCalls = emptyList())
        }
    }
""")

REGISTRY_T_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class ToolRegistryTest {
        @Test fun `unknown tool is an error result not a throw`() {}
        @Test fun `malformed arguments surface as a handler exception error`() {}
    }
""")

AGENT_T_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class ToolCallAgentTest {
        @Test fun `executes a tool then answers on the next round`() {}
        @Test fun `stops at max rounds when the model keeps calling tools`() {}
        @Test fun `a cancelled token stops the loop before it starts`() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/ToolRegistry.kt", REGISTRY_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/ToolCallAgent.kt", AGENT_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt", PROVIDER_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/engine/ToolRegistryTest.kt", REGISTRY_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/engine/ToolCallAgentTest.kt", AGENT_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_tool_agent_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_tool_agent_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_registry_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/engine/ToolRegistry.kt").unlink()
    r = run_android_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["registry_dispatch"] is False


def test_agent_without_cancellation_check_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/ToolCallAgent.kt"
    p.write_text(AGENT_KT.replace("cancellation.cancelled", "false"), encoding="utf-8")
    r = run_android_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["agent_cancellation_between_rounds"] is False


def test_provider_without_tool_message_wire_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    p.write_text(PROVIDER_KT.replace('put("tool_call_id", m.toolCallId.orEmpty())', 'put("toolz", 1)'), encoding="utf-8")
    r = run_android_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["provider_tool_message_wire"] is False
