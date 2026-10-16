"""Pytest wrapper + synthetic-tree RED proof for the agent-correctness gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM tests in the Android APK job. Here we prove the gate
itself: it passes on a synthetic tree that carries every pinned string, and
it is RED on an empty tree (nothing built yet).
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_agent_correctness import run_android_agent_correctness_smoke

BRIDGE = textwrap.dedent("""\
    sealed interface ChatBridgeState { data object Stopped : ChatBridgeState }
    class LolaChatBridge(private val controller: C) {
        @Volatile
        var onAgentEvent: ((AgentEvent) -> Unit)? = null
        suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): ChatBridgeState {
            val clean = prompt.trim()
            val answer = withContext(Dispatchers.Default) { controller.submit(clean, mode) }
            return try {
                ChatBridgeState.Ready
            } catch (e: Cancelled) {
                ChatBridgeState.Stopped
            } catch (t: Throwable) {
                ChatBridgeState.Failed
            }
        }
        suspend fun submitAgent(prompt: String): ChatBridgeState {
            val clean = prompt.trim()
            return try {
                ChatBridgeState.Ready
            } catch (e: Cancelled) {
                ChatBridgeState.Stopped
            } catch (t: Throwable) {
                ChatBridgeState.Failed
            }
        }
    }
""")

CONTROLLER = textwrap.dedent("""\
    import com.msa.lola.brain.ConversationMemory
    class LolaRuntimeController(private val local: LocalEngine) {
        val agentMemory = ConversationMemory()
        private val privacyClassifier = PrivacyClassifier()
        suspend fun submit(prompt: String, mode: RoutingMode): RuntimeAnswer {
            agentMemory.remember("user", clean)
            agentMemory.remember("assistant", result.text)
            return RuntimeAnswer(session, result)
        }
        suspend fun submitAgent(prompt: String, onEvent: (suspend (AgentEvent) -> Unit)? = null): AgentRuntimeAnswer {
            val clean = prompt.trim()
            val sensitivity = privacyClassifier.classify(clean)
            val forceLocal = sensitivity is PrivacySensitivity.Sensitive
            agentMemory.remember("user", clean)
            val answer = BrainToolAgent(cloud, local, agentMemory).answer(clean, token, onEvent, forceLocal)
            agentMemory.remember("assistant", answer.text)
            return AgentRuntimeAnswer(session, answer)
        }
    }
    data class AgentRuntimeAnswer(val session: InferenceSession, val result: BrainToolAnswer)
""")

BRAIN = textwrap.dedent("""\
    class BrainToolAgent(cloud: AIProvider, local: LocalEngine, memory: ConversationMemory = ConversationMemory(), maxRounds: Int = 8) {
        suspend fun answer(
            prompt: String,
            cancellation: Cancellation = Cancellation.NONE,
            onEvent: (suspend (AgentEvent) -> Unit)? = null,
            forceLocal: Boolean = false,
        ): BrainToolAnswer {
            if (forceLocal || !cloud.health().ready) { }
            return BrainToolAnswer("x", "local", "DONE", 0, emptyList())
        }
    }
""")

BRIDGE_TEST = textwrap.dedent("""\
    class LolaChatBridgeAgentTest {
        fun submitAgent_sensitive_prompt_with_ready_cloud_stays_on_device() {
            assertEquals(0, cloud.calls)
        }
        fun submit_normal_prompt_routes_to_cloud_and_maps_ready() { }
        fun submit_cancelled_maps_to_stopped_not_failed() {
            state is ChatBridgeState.Stopped
        }
    }
""")


def _synthetic_tree(root: Path) -> None:
    main = root / "android/app/src/main/java/com/msa/lola"
    test = root / "android/app/src/test/java/com/msa/lola"
    for d in (main / "chat", main / "runtime", main / "brain", test / "chat"):
        d.mkdir(parents=True, exist_ok=True)
    (main / "chat" / "LolaChatBridge.kt").write_text(BRIDGE, encoding="utf-8")
    (main / "runtime" / "LolaRuntimeController.kt").write_text(CONTROLLER, encoding="utf-8")
    (main / "brain" / "BrainToolAgent.kt").write_text(BRAIN, encoding="utf-8")
    (test / "chat" / "LolaChatBridgeAgentTest.kt").write_text(BRIDGE_TEST, encoding="utf-8")


def test_gate_passes_on_synthetic_tree(tmp_path: Path) -> None:
    _synthetic_tree(tmp_path)
    r = run_android_agent_correctness_smoke(tmp_path)
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {[c['check'] for c in failed]}"
    assert r["model_calls"] == 0


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_agent_correctness_smoke(tmp_path)
    assert not r["passed"]
    assert all(not c["ok"] for c in r["checks"])


def test_real_tree_passes() -> None:
    r = run_android_agent_correctness_smoke()
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {[c['check'] for c in failed]}"
