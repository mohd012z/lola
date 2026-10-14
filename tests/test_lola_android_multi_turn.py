"""Minda multi-turn gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots that lose the structured-history wiring, and
makes 0 model calls. The JVM behavior tests (real messages[] emission, legacy
shape preserved, adapter no-double-send) run in the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_multi_turn import run_android_multi_turn_smoke

REAL = Path(__file__).resolve().parent.parent

AI_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    data class ChatMessage(val role: String, val content: String)
    data class GenerateRequest(
        val prompt: String,
        val system: String? = null,
        val history: List<ChatMessage> = emptyList(),
    )
""")

PROVIDER_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class OpenAiCompatibleProvider {
        fun generate(request: GenerateRequest) {
            request.history.forEach { turn -> put("role", turn.role).put("content", turn.content) }
            put("role", "user").put("content", request.prompt)
        }
    }
""")

MEMORY_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class ConversationMemory {
        fun contextFor(nextUserMessage: String): String = ""
        fun historyFor(nextUserMessage: String): List<ConversationTurn> = turns.toList()
    }
""")

ORCHESTRATOR_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class BrainOrchestrator {
        fun answer() {
            val history = memory.historyFor(prompt)
            external.complete(ExternalBrainRequest(prompt = prompt, context = context, history = history))
        }
    }
""")

ADAPTER_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    import com.msa.lola.engine.ChatMessage
    class EngineProviderAdapter {
        fun complete(request: ExternalBrainRequest) {
            val history = request.history.map { ChatMessage(it.role, it.content) }
            val system = if (history.isEmpty()) request.context else null
            provider.generate(GenerateRequest(prompt = request.prompt, system = system, history = history))
        }
    }
""")

PROVIDER_T_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class OpenAiCompatibleProviderTest {
        @Test fun multiTurnHistoryBecomesMessagesArray() { ChatMessage("u", "c") }
        @Test fun emptyHistoryPreservesLegacyTwoMessageShape() {}
    }
""")

ADAPTER_T_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class EngineProviderAdapterTest {
        @Test fun `history maps to provider messages and suppresses legacy system`() {}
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
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/ConversationMemory.kt", MEMORY_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/BrainOrchestrator.kt", ORCHESTRATOR_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/EngineProviderAdapter.kt", ADAPTER_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/engine/OpenAiCompatibleProviderTest.kt", PROVIDER_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/brain/EngineProviderAdapterTest.kt", ADAPTER_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_multi_turn_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_multi_turn_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_chat_message_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/AIProvider.kt"
    p.write_text(AI_KT.replace("data class ChatMessage(val role: String, val content: String)",
                               "class ChatMessage"), encoding="utf-8")
    r = run_android_multi_turn_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["chat_message_type"] is False


def test_provider_without_history_emit_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    p.write_text(PROVIDER_KT.replace("request.history.forEach", "ignored.forEach"), encoding="utf-8")
    r = run_android_multi_turn_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["provider_emits_history_entries"] is False


def test_adapter_without_no_double_send_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/brain/EngineProviderAdapter.kt"
    # the legacy system=context is no longer suppressed when history is present
    p.write_text(ADAPTER_KT.replace("if (history.isEmpty()) request.context else null",
                                    "request.context"), encoding="utf-8")
    r = run_android_multi_turn_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["adapter_suppresses_system_when_history"] is False
