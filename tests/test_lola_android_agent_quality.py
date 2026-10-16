"""Pytest wrapper + synthetic-tree RED proof for the agent-quality Phase B gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM tests in the Android APK job. Here we prove the gate
itself: it passes on a synthetic tree that carries every pinned string, and it
is RED on an empty tree (nothing built yet).
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_agent_quality import run_android_agent_quality_smoke

PROMPT = '''\
    object AgentSystemPrompt {
        const val TEXT: String = """You are Lola.
            Rules:
            1. Answer directly for questions you can resolve yourself.
            - local_answer: delegate a self-contained question.
            - recall: read the retained conversation memory.
        """
    }
'''

AGENT = textwrap.dedent("""\
    import com.msa.lola.engine.ChatMessage
    class BrainToolAgent(cloud: AIProvider, local: LocalEngine) {
        suspend fun answer(prompt: String, memory: ConversationMemory): BrainToolAnswer {
            val clean = prompt.trim()
            val turns = memory.historyFor(clean)
            val prior = if (turns.lastOrNull()?.content == clean) turns.dropLast(1) else turns
            val history = prior.map { ChatMessage(role = it.role, content = it.content) }
            agent.run(clean, cloud, registry, system = AgentSystemPrompt.TEXT, history = history)
        }
    }
""")

TCA = textwrap.dedent("""\
    class ToolCallAgent {
        suspend fun run(
            prompt: String,
            provider: AIProvider,
            registry: ToolRegistry,
            system: String? = null,
            history: List<ChatMessage> = emptyList(),
        ): AgentResult {
            val messages = mutableListOf<ChatMessage>()
            system?.takeIf { it.isNotBlank() }?.let { messages.add(ChatMessage("system", it)) }
            messages.addAll(history)
            messages.add(ChatMessage("user", prompt))
            return AgentResult(messages)
        }
    }
""")

REGISTRY = textwrap.dedent("""\
    class LolaToolRegistry {
        fun build() {
            // local_answer — delegate a SELF-CONTAINED question (additionalProperties:false)
            // recall — read the bounded memory (additionalProperties:false)
        }
    }
""")

AGENT_TEST = textwrap.dedent("""\
    class BrainToolAgentTest {
        fun `first round carries the planner system prompt`() { }
        fun `prior turns reach the cloud without duplicating the current prompt`() { }
    }
""")

TCA_TEST = textwrap.dedent("""\
    class ToolCallAgentTest {
        fun `history is sent after the system message and before the prompt`() { }
    }
""")


def _synthetic_tree(root: Path) -> None:
    main = root / "android/app/src/main/java/com/msa/lola"
    test = root / "android/app/src/test/java/com/msa/lola"
    for d in (main / "brain", main / "engine", test / "brain", test / "engine"):
        d.mkdir(parents=True, exist_ok=True)
    (main / "brain" / "AgentSystemPrompt.kt").write_text(PROMPT, encoding="utf-8")
    (main / "brain" / "BrainToolAgent.kt").write_text(AGENT, encoding="utf-8")
    (main / "brain" / "LolaToolRegistry.kt").write_text(REGISTRY, encoding="utf-8")
    (main / "engine" / "ToolCallAgent.kt").write_text(TCA, encoding="utf-8")
    (test / "brain" / "BrainToolAgentTest.kt").write_text(AGENT_TEST, encoding="utf-8")
    (test / "engine" / "ToolCallAgentTest.kt").write_text(TCA_TEST, encoding="utf-8")


def test_gate_passes_on_synthetic_tree(tmp_path: Path) -> None:
    _synthetic_tree(tmp_path)
    r = run_android_agent_quality_smoke(tmp_path)
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {[c['check'] for c in failed]}"
    assert r["model_calls"] == 0


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_agent_quality_smoke(tmp_path)
    assert not r["passed"]
    assert all(not c["ok"] for c in r["checks"])


def test_real_tree_passes() -> None:
    r = run_android_agent_quality_smoke()
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {[c['check'] for c in failed]}"
