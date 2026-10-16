#!/usr/bin/env python3
"""Agent-quality Phase B gate (source-level; follow-up to the #222 correctness slice).

Context: the 2026-10-15 chat/agent deepdive (Phase B, "answer quality") found the
LIVE agent path hands the cloud planner a 27B model the user message plus two THIN
tool schemas and NOTHING else — no persona, no guidance on when to use a tool vs
answer directly (tool usage was model-default luck), and NO multi-turn history
(`historyFor` existed but was never wired into the cloud's `messages[]`).

This slice closes both gaps at the single seam where the brain calls the engine:
  1. brain/AgentSystemPrompt — a short, prescriptive planner system prompt (names
     both tools + the "answer directly" rule + anti-loop rule), passed to the cloud
     as a `system` message on every agent turn.
  2. brain/BrainToolAgent + engine/ToolCallAgent — the retained ConversationMemory
     is now sent as real `messages[]` (after `system`, before the final user turn),
     and the trailing identical turn (the controller's Phase A remember-first) is
     dropped so the current prompt is never sent twice.
  3. brain/LolaToolRegistry — both tool schemas tightened (`additionalProperties:false`,
     self-contained-question guidance) so the planner's tool choice is well-formed.

Backward-compat: `ToolCallAgent.run`'s new `history` param is defaulted to
`emptyList()` and inserted AFTER `system` — every positional call site (the 9 engine
tests) is untouched, and a default agent call still builds the exact pre-change
messages[] (system?, user prompt) shape.

Deterministic, stdlib-only, 0 model calls.

Usage: python3 lola_android_agent_quality.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_agent_quality_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    prompt = _read(main / "brain/AgentSystemPrompt.kt")
    agent = _read(main / "brain/BrainToolAgent.kt")
    registry = _read(main / "brain/LolaToolRegistry.kt")
    tca = _read(main / "engine/ToolCallAgent.kt")
    agent_t = _read(test / "brain/BrainToolAgentTest.kt")
    tca_t = _read(test / "engine/ToolCallAgentTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. AgentSystemPrompt — the planner prompt is a single source of truth
    checks.append(("system_prompt_object_exists",
                   "object AgentSystemPrompt" in prompt and "const val TEXT: String" in prompt))
    checks.append(("system_prompt_names_both_tools_and_direct_rule",
                   "local_answer" in prompt and "recall" in prompt
                   and "Answer directly" in prompt))

    # 2. BrainToolAgent — passes system + history to the engine
    checks.append(("brain_passes_system_prompt",
                   "AgentSystemPrompt.TEXT" in agent
                   and "import com.msa.lola.engine.ChatMessage" in agent))
    checks.append(("brain_passes_history_to_run",
                   "history =" in agent and "memory.historyFor(clean)" in agent))
    checks.append(("brain_dedupes_trailing_current_turn",
                   "turns.lastOrNull()?.content == clean" in agent
                   and "turns.dropLast(1)" in agent))

    # 3. ToolCallAgent — accepts history, positions it system -> history -> prompt
    checks.append(("toolcallagent_accepts_history_param",
                   "history: List<ChatMessage> = emptyList()" in tca))
    _sys = tca.find('messages.add(ChatMessage("system", it))')
    _hist = tca.find("messages.addAll(history)")
    _usr = tca.find('messages.add(ChatMessage("user", prompt))')
    checks.append(("toolcallagent_history_between_system_and_prompt",
                   -1 < _sys < _hist < _usr))

    # 4. LolaToolRegistry — tightened schemas (additionalProperties is new on this branch)
    checks.append(("tool_schema_local_answer_tightened",
                   "additionalProperties" in registry
                   and "self-contained" in registry.lower()))
    checks.append(("tool_schema_recall_tightened",
                   registry.count("additionalProperties") >= 2))

    # 5. JVM falsification tests (executed in the Android APK job)
    checks.append(("jvm_brain_system_prompt_test",
                   "first round carries the planner system prompt" in agent_t))
    checks.append(("jvm_brain_history_test",
                   "prior turns reach the cloud without duplicating the current prompt" in agent_t))
    checks.append(("jvm_engine_history_position_test",
                   "history is sent after the system message" in tca_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_agent_quality",
        "phase": "agent-quality-phase-b",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_agent_quality_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
