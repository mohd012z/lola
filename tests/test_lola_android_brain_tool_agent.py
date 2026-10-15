"""Brain tool-agent gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots that lose the brain-tool wiring, and makes 0
model calls. The JVM behavior tests (local_answer delegation, recall, the
cloud-delegates-to-local end-to-end run, LOCAL_ONLY no-upload, LOCAL_DOWN,
cancellation) run in the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_brain_tool_agent import run_android_brain_tool_agent_smoke

REAL = Path(__file__).resolve().parent.parent

REGISTRY_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    import com.msa.lola.engine.Cancellation
    import com.msa.lola.engine.GenerateRequest
    import com.msa.lola.engine.LocalEngine
    import com.msa.lola.engine.ToolHandler
    import com.msa.lola.engine.ToolRegistry
    import com.msa.lola.engine.ToolSpec
    import kotlinx.coroutines.runBlocking
    class LolaToolRegistry(private val localEngine: LocalEngine, private val memory: ConversationMemory) {
        fun build(): ToolRegistry = ToolRegistry().apply {
            register(ToolSpec(name = "local_answer", description = "d", parameters = "{}"), ToolHandler {
                if (!runBlocking { localEngine.health().ready }) "local engine not ready"
                else runBlocking { localEngine.generate(GenerateRequest(prompt = "q"), Cancellation.NONE).text }
            })
            register(ToolSpec(name = "recall", description = "d", parameters = "{}"), ToolHandler { memory.contextFor("next") })
        }
    }
""")

AGENT_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    import com.msa.lola.engine.AIProvider
    import com.msa.lola.engine.Cancellation
    import com.msa.lola.engine.GenerateRequest
    import com.msa.lola.engine.LocalEngine
    import com.msa.lola.engine.ToolCall
    import com.msa.lola.engine.ToolCallAgent
    data class BrainToolAnswer(val text: String, val via: String, val status: String, val rounds: Int, val toolCalls: List<ToolCall>)
    class BrainToolAgent(private val cloud: AIProvider, private val local: LocalEngine, private val memory: ConversationMemory = ConversationMemory(), private val maxRounds: Int = 8) {
        init { require(maxRounds >= 1) { "maxRounds must be >= 1" } }
        suspend fun answer(prompt: String, cancellation: Cancellation = Cancellation.NONE): BrainToolAnswer {
            val clean = prompt.trim()
            val cloudReady = cloud.health().ready
            if (!cloudReady) {
                val localReady = local.health().ready
                if (!localReady) return BrainToolAnswer("local engine not ready", "local", "LOCAL_DOWN", 0, emptyList())
                val r = local.generate(GenerateRequest(prompt = clean), cancellation)
                return BrainToolAnswer(r.text, "local", "DONE", 0, emptyList())
            }
            val agent = ToolCallAgent(maxRounds)
            val res = agent.run(prompt = clean, provider = cloud, registry = LolaToolRegistry(local, memory).build(), cancellation = cancellation)
            return BrainToolAnswer(res.text, "cloud", res.status, res.rounds, res.toolCalls)
        }
    }
""")

REGISTRY_T_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class LolaToolRegistryTest {
        @Test fun `local_answer delegates to the on-device engine`() {}
        @Test fun `recall returns the bounded conversation memory`() {}
    }
""")

AGENT_T_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class BrainToolAgentTest {
        @Test fun `cloud delegates heavy work to the on-device engine as a tool`() {}
        @Test fun `cloud down answers on-device and never uploads the prompt`() {}
        @Test fun `both down is a controlled LOCAL_DOWN not a crash`() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/LolaToolRegistry.kt", REGISTRY_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/BrainToolAgent.kt", AGENT_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/brain/LolaToolRegistryTest.kt", REGISTRY_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/brain/BrainToolAgentTest.kt", AGENT_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_brain_tool_agent_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_brain_tool_agent_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_local_answer_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/LolaToolRegistry.kt"
    p.write_text(REGISTRY_KT.replace('"local_answer"', '"local_anser"'), encoding="utf-8")
    r = run_android_brain_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["registry_registers_local_answer"] is False


def test_agent_without_local_only_fallback_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/BrainToolAgent.kt"
    p.write_text(AGENT_KT.replace("local.generate(GenerateRequest(prompt = clean)", "local.generate(GenerateRequest(prompt = clean))"), encoding="utf-8")
    # remove the on-device answer path entirely -> the local-only check fails
    p.write_text(AGENT_KT.replace('local.generate(GenerateRequest(prompt = clean), cancellation)', 'X'), encoding="utf-8")
    r = run_android_brain_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["agent_local_only_when_cloud_down"] is False


def test_agent_without_local_down_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/BrainToolAgent.kt"
    p.write_text(AGENT_KT.replace('"LOCAL_DOWN"', '"LOCAL_DOWN_GONE"'), encoding="utf-8")
    r = run_android_brain_tool_agent_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["agent_both_down_is_local_down"] is False
