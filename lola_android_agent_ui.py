#!/usr/bin/env python3
"""Phase A agent-UI gate (source-level; follow-up to #206 brain tool-agent).

Context: #206 landed BrainToolAgent (cloud plans, lola tools execute) in the
brain, unit-proven but unreachable from the user. Phase A makes lola a
USER-FACING agent in the existing chat screen:
  - engine/AgentEvent: coarse progress events (ROUND / TOOL_CALL /
    TOOL_RESULT / SERVE_LOCAL / AGENT_DONE) so the UI shows live activity.
  - engine/ToolCallAgent.run gains an optional onEvent callback (null = no-op,
    byte-for-byte prior behavior).
  - brain/BrainToolAgent.answer threads onEvent through + SERVE_LOCAL/AGENT_DONE.
  - runtime/LolaRuntimeController.submitAgent: agent mode with the SAME
    lifecycle contract as submit (session row, token, Stop/cancelAll) — routed
    through BrainToolAgent; AgentRuntimeAnswer.
  - chat/LolaChatBridge.submitAgent: withContext(Dispatchers.Default) — the ANR
    guard (local_answer bridges the suspend GGUF engine with runBlocking, so
    the agent must NOT run on the main thread) — + main-thread event hop +
    ChatBridgeState.Ready(agent=AgentInfo) with the tool trace.
  - chat/LolaLiveChatScreen: Agent selector (legacy chip or compact mode menu), live
    progress line under the spinner, AGENT provenance card (via/status/rounds
    + tools the model called), Run/Send button.

Deterministic, stdlib, no Android, no network, 0 model calls (21 checks).

Usage: python3 lola_android_agent_ui.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_agent_ui_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    event = _read(main / "engine/AgentEvent.kt")
    agent_loop = _read(main / "engine/ToolCallAgent.kt")
    brain = _read(main / "brain/BrainToolAgent.kt")
    controller = _read(main / "runtime/LolaRuntimeController.kt")
    bridge = _read(main / "chat/LolaChatBridge.kt")
    screen = _read(main / "chat/LolaLiveChatScreen.kt")
    loop_t = _read(test / "engine/ToolCallAgentTest.kt")
    controller_t = _read(test / "runtime/LolaRuntimeControllerTest.kt")
    bridge_t = _read(test / "chat/LolaChatBridgeAgentTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. engine/AgentEvent — the progress contract
    checks.append(("agent_event_type",
                   "data class AgentEvent" in event
                   and "val phase: String" in event
                   and "val round: Int" in event
                   and "val tool: String? = null" in event))

    # 2. ToolCallAgent — emits ROUND/TOOL_CALL/TOOL_RESULT, null = no-op
    checks.append(("loop_accepts_on_event",
                   "onEvent: (suspend (AgentEvent) -> Unit)? = null" in agent_loop))
    checks.append(("loop_emits_round_event",
                   'AgentEvent(phase = "ROUND"' in agent_loop))
    checks.append(("loop_emits_tool_call_event",
                   'AgentEvent(phase = "TOOL_CALL"' in agent_loop))
    checks.append(("loop_emits_tool_result_event",
                   'AgentEvent(phase = "TOOL_RESULT"' in agent_loop))

    # 3. BrainToolAgent — threads events + SERVE_LOCAL/AGENT_DONE
    checks.append(("brain_threads_on_event",
                   "onEvent: (suspend (AgentEvent) -> Unit)? = null" in brain
                   and "onEvent = onEvent" in brain))
    checks.append(("brain_serve_local_event",
                   'AgentEvent(phase = "SERVE_LOCAL"' in brain))
    checks.append(("brain_agent_done_event",
                   'AgentEvent(phase = "AGENT_DONE"' in brain))

    # 4. runtime controller — submitAgent with the submit() lifecycle contract
    checks.append(("controller_submit_agent",
                   "suspend fun submitAgent(" in controller
                   and "BrainToolAgent(cloud, local).answer(clean, token, onEvent)" in controller
                   and "data class AgentRuntimeAnswer" in controller))
    checks.append(("controller_agent_session_accounting",
                   "InferenceSession(newRequestId(), RoutingMode.HYBRID, now())" in controller
                   and '"agent-${answer.via}"' in controller))

    # 5. chat bridge — the ANR guard + main-thread hop + agent provenance
    checks.append(("bridge_submit_agent",
                   "suspend fun submitAgent(prompt: String): ChatBridgeState" in bridge))
    checks.append(("bridge_runs_off_main_thread",
                   "withContext(Dispatchers.Default)" in bridge))
    checks.append(("bridge_hops_events_to_main",
                   "withContext(Dispatchers.Main)" in bridge
                   and "var onAgentEvent: ((AgentEvent) -> Unit)? = null" in bridge))
    checks.append(("bridge_agent_info_on_ready",
                   "data class AgentInfo" in bridge
                   and "val agent: AgentInfo? = null" in bridge
                   and "agent = AgentInfo(res.via, res.status, res.rounds, trace)" in bridge))

    # 6. screen — the user-facing agent
    # Both the original chip and the compact menu must expose real agent selection.
    legacy_agent = ("var agentMode by remember { mutableStateOf(false) }" in screen
                    and "FilterChip(" in screen and '"Agent"' in screen
                    and "agentMode = !agentMode" in screen)
    compact_agent = ("var agentMode by rememberSaveable { mutableStateOf(false) }" in screen
                     and "DropdownMenu(expanded = modeMenu" in screen
                     and "onClick = { modeMenu = true }" in screen
                     and 'DropdownMenuItem(text = { Text("Agent · cloud capable") }' in screen
                     and "agentMode = true; mseepeeMode = false; modeMenu = false" in screen
                     and "mode = item; agentMode = false; mseepeeMode = false; modeMenu = false" in screen)
    checks.append(("screen_agent_toggle", legacy_agent or compact_agent))
    checks.append(("screen_live_progress",
                   "bridge.onAgentEvent = { event ->" in screen
                   and "agentProgress" in screen
                   and "agent • round" in screen))
    checks.append(("screen_agent_card",
                   "current.agent" in screen
                   and '"AGENT"' in screen
                   and "Tools the model called" in screen))
    checks.append(("screen_run_submit_agent",
                   "bridge.submitAgent(submitted)" in screen
                   and ('if (agentMode) "Run" else "Send"' in screen
                        or 'if (agentMode || mseepeeMode) "Run" else "Send"' in screen)))

    # 7. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_event_tests",
                   "emits a round event per provider round and tool events per call" in loop_t
                   and "a failing tool reports its error in the result event" in loop_t
                   and "a null event callback keeps the prior behavior byte for byte" in loop_t))
    checks.append(("jvm_controller_agent_tests",
                   "submitAgent_delegates_to_on_device_engine_and_reports_trace" in controller_t
                   and "submitAgent_with_cloud_down_answers_on_device_without_uploading" in controller_t
                   and "submitAgent_with_both_down_is_local_down_not_a_crash" in controller_t))
    checks.append(("jvm_bridge_agent_tests",
                   "class LolaChatBridgeAgentTest" in bridge_t
                   and "Dispatchers.setMain" in bridge_t
                   and "submitAgent_returns_agent_provenance_and_tool_trace" in bridge_t
                   and "submitAgent_delivers_progress_events_to_the_ui_callback" in bridge_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_agent_ui",
        "phase": "agent-ui-phase-a",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_agent_ui_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
