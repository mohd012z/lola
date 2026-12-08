"""Phase A agent-UI gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots that lose the agent-UI wiring, 0 model
calls. The JVM behavior tests (event emission, submitAgent delegation + trace,
cloud-down no-upload, LOCAL_DOWN, the Dispatchers.Main hop in the bridge) run in
the Android APK CI job.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_agent_ui import run_android_agent_ui_smoke

REAL = Path(__file__).resolve().parent.parent

EVENT_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    data class AgentEvent(
        val phase: String,
        val round: Int = 0,
        val tool: String? = null,
        val detail: String? = null,
    )
""")

LOOP_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class ToolCallAgent(private val maxRounds: Int = 8) {
        suspend fun run(prompt: String, provider: AIProvider, registry: ToolRegistry,
            system: String? = null, cancellation: Cancellation = Cancellation.NONE,
            onEvent: (suspend (AgentEvent) -> Unit)? = null): ToolAgentResult {
            onEvent?.invoke(AgentEvent(phase = "ROUND"))
            onEvent?.invoke(AgentEvent(phase = "TOOL_CALL"))
            onEvent?.invoke(AgentEvent(phase = "TOOL_RESULT"))
            return ToolAgentResult("", "DONE", 1, emptyList(), emptyList())
        }
    }
""")

BRAIN_KT = textwrap.dedent("""\
    package com.msa.lola.brain
    class BrainToolAgent(private val cloud: AIProvider, private val local: LocalEngine) {
        suspend fun answer(prompt: String, cancellation: Cancellation = Cancellation.NONE,
            onEvent: (suspend (AgentEvent) -> Unit)? = null): BrainToolAnswer {
            onEvent?.invoke(AgentEvent(phase = "SERVE_LOCAL"))
            val res = ToolCallAgent().run(prompt, cloud, ToolRegistry(), onEvent = onEvent)
            onEvent?.invoke(AgentEvent(phase = "AGENT_DONE"))
            return BrainToolAnswer(res.text, "cloud", res.status, res.rounds, res.toolCalls)
        }
    }
""")

CONTROLLER_KT = textwrap.dedent("""\
    package com.msa.lola.runtime
    class LolaRuntimeController(private val local: LocalEngine, private val external: List<AIProvider> = emptyList()) {
        suspend fun submitAgent(prompt: String, onEvent: (suspend (AgentEvent) -> Unit)? = null): AgentRuntimeAnswer {
            val session = InferenceSession(newRequestId(), RoutingMode.HYBRID, now())
            val token = Cancellation()
            val cloud: AIProvider = external.firstOrNull() ?: stub
            val answer = BrainToolAgent(cloud, local).answer(clean, token, onEvent)
            provider = "agent-${answer.via}"
            return AgentRuntimeAnswer(session, answer)
        }
    }
    data class AgentRuntimeAnswer(val session: InferenceSession, val result: BrainToolAnswer)
""")

BRIDGE_KT = textwrap.dedent("""\
    package com.msa.lola.chat
    class LolaChatBridge(private val controller: LolaRuntimeController) {
        var onAgentEvent: ((AgentEvent) -> Unit)? = null
        suspend fun submitAgent(prompt: String): ChatBridgeState {
            val answer = withContext(Dispatchers.Default) {
                controller.submitAgent(clean) { event ->
                    onAgentEvent?.let { cb -> withContext(Dispatchers.Main) { cb(event) } }
                }
            }
            val res = answer.result
            val trace = res.toolCalls.map { it.name }
            return ChatBridgeState.Ready(response, provider, res.via == "local",
                agent = AgentInfo(res.via, res.status, res.rounds, trace))
        }
    }
    data class AgentInfo(val via: String, val status: String, val rounds: Int, val tools: List<String>)
    sealed interface ChatBridgeState {
        data class Ready(val response: LolaResponseV1, val provider: String, val local: Boolean,
            val agent: AgentInfo? = null) : ChatBridgeState
    }
""")

SCREEN_KT = textwrap.dedent("""\
    package com.msa.lola.chat
    @Composable fun LolaLiveChatScreen(bridge: LolaChatBridge) {
        var agentMode by remember { mutableStateOf(false) }
        var agentProgress by remember { mutableStateOf("") }
        DisposableEffect(Unit) {
            bridge.onAgentEvent = { event ->
                agentProgress = when (event.phase) {
                    "ROUND" -> "agent • round ${event.round}"
                    else -> ""
                }
            }
        }
        FilterChip(selected = agentMode, onClick = { agentMode = !agentMode }, label = { Text("Agent") })
        val a = current.agent
        if (a != null) { Text("AGENT"); Text("Tools the model called") }
        val next = if (agentMode) { bridge.submitAgent(submitted) } else { bridge.submit(submitted, mode) }
        Button(onClick = {}) { Text(if (agentMode) "Run" else "Send") }
    }
""")

LOOP_T_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class ToolCallAgentTest {
        @Test fun `emits a round event per provider round and tool events per call`() {}
        @Test fun `a failing tool reports its error in the result event`() {}
        @Test fun `a null event callback keeps the prior behavior byte for byte`() {}
    }
""")

CONTROLLER_T_KT = textwrap.dedent("""\
    package com.msa.lola.runtime
    class LolaRuntimeControllerTest {
        @Test fun `submitAgent_delegates_to_on_device_engine_and_reports_trace`() {}
        @Test fun `submitAgent_with_cloud_down_answers_on_device_without_uploading`() {}
        @Test fun `submitAgent_with_both_down_is_local_down_not_a_crash`() {}
    }
""")

BRIDGE_T_KT = textwrap.dedent("""\
    package com.msa.lola.chat
    class LolaChatBridgeAgentTest {
        @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
        @Test fun `submitAgent_returns_agent_provenance_and_tool_trace`() {}
        @Test fun `submitAgent_delivers_progress_events_to_the_ui_callback`() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src"
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/AgentEvent.kt", EVENT_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/engine/ToolCallAgent.kt", LOOP_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/brain/BrainToolAgent.kt", BRAIN_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/runtime/LolaRuntimeController.kt", CONTROLLER_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/chat/LolaChatBridge.kt", BRIDGE_KT)
    _write(tmp, f"{base}/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt", SCREEN_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/engine/ToolCallAgentTest.kt", LOOP_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/runtime/LolaRuntimeControllerTest.kt", CONTROLLER_T_KT)
    _write(tmp, f"{base}/test/java/com/msa/lola/chat/LolaChatBridgeAgentTest.kt", BRIDGE_T_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_agent_ui_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_agent_ui_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_agent_event_type_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/AgentEvent.kt"
    p.write_text("package com.msa.lola.engine\nclass AgentEventX\n", encoding="utf-8")
    r = run_android_agent_ui_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["agent_event_type"] is False


def test_bridge_without_off_main_thread_guard_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaChatBridge.kt"
    p.write_text(BRIDGE_KT.replace("withContext(Dispatchers.Default)", "withContext(Dispatchers.Unconfined)"), encoding="utf-8")
    r = run_android_agent_ui_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["bridge_runs_off_main_thread"] is False


def test_bridge_without_main_thread_event_hop_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaChatBridge.kt"
    p.write_text(BRIDGE_KT.replace("withContext(Dispatchers.Main)", "withContext(Dispatchers.IO)"), encoding="utf-8")
    r = run_android_agent_ui_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["bridge_hops_events_to_main"] is False


def test_screen_without_agent_toggle_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt"
    p.write_text(SCREEN_KT.replace('Text("Agent")', 'Text("Agents")'), encoding="utf-8")
    r = run_android_agent_ui_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["screen_agent_toggle"] is False


COMPACT_SCREEN_KT = SCREEN_KT.replace(
    "var agentMode by remember { mutableStateOf(false) }",
    "var agentMode by rememberSaveable { mutableStateOf(false) }",
).replace(
    'FilterChip(selected = agentMode, onClick = { agentMode = !agentMode }, label = { Text("Agent") })',
    '''TextButton(onClick = { modeMenu = true }) { Text("Mode") }
    DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
        DropdownMenuItem(text = { Text("Agent · cloud capable") }, onClick = {
            agentMode = true; mseepeeMode = false; modeMenu = false
        })
        DropdownMenuItem(text = { Text("Auto") }, onClick = {
            mode = item; agentMode = false; mseepeeMode = false; modeMenu = false
        })
    }''',
)


def test_compact_menu_exposes_agent_and_preserves_routing(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt"
    p.write_text(COMPACT_SCREEN_KT, encoding="utf-8")
    assert run_android_agent_ui_smoke(root)["passed"] is True


def test_compact_menu_without_agent_activation_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt"
    p.write_text(COMPACT_SCREEN_KT.replace("agentMode = true;", "agentMode = false;"), encoding="utf-8")
    r = run_android_agent_ui_smoke(root)
    assert r["passed"] is False
    assert {c["check"]: c["ok"] for c in r["checks"]}["screen_agent_toggle"] is False
