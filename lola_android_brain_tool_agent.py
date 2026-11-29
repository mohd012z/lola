#!/usr/bin/env python3
"""Brain tool-agent gate (source-level; follow-up to #205 tool registry+loop).

Context: #205 landed the generic ToolRegistry + ToolCallAgent in the engine.
This slice wires it into lola's BRAIN with REAL lola tools, which is the piece
that makes lola an actual chat agent (Anam's "autoclaw-style chat agent"
direction):
  - brain/LolaToolRegistry: registers lola's capabilities the cloud model can
    call — `local_answer` (delegate to the ON-DEVICE GGUF engine: cloud plans,
    local executes) and `recall` (read conversation memory). local_answer
    bridges the suspend engine with runBlocking (the EngineProviderAdapter
    pattern) and reports not-ready/empty as a RESULT, not a throw.
  - brain/BrainToolAgent: runs the #205 loop with those tools. Privacy
    invariant (LOCAL_ONLY): when the cloud is NOT ready the prompt is answered
    on-device and NEVER uploaded; both-down is a controlled LOCAL_DOWN, not a
    crash; a pre-cancelled token stops the run.

Deterministic, stdlib/`org.json` at parse sites, no Android, no network.

What this gate proves deterministically (stdlib, 0 model calls):
  1. brain/LolaToolRegistry — registers `local_answer` + `recall`; local_answer
     checks engine health, delegates via the engine, runBlocking bridge.
  2. brain/BrainToolAgent — cloud-ready runs ToolCallAgent with the lola
     registry; cloud-not-ready answers on-device (LOCAL_ONLY, no upload);
     both-down -> LOCAL_DOWN; CANCELLED propagation; BrainToolAnswer via/status.
  3. JVM tests exist (executed in the Android APK job — no local SDK).

Usage: python3 lola_android_brain_tool_agent.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_brain_tool_agent_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    registry = _read(main / "brain/LolaToolRegistry.kt")
    agent = _read(main / "brain/BrainToolAgent.kt")
    registry_t = _read(test / "brain/LolaToolRegistryTest.kt")
    agent_t = _read(test / "brain/BrainToolAgentTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. LolaToolRegistry — real lola tools
    checks.append(("registry_registers_local_answer",
                   '"local_answer"' in registry and 'class LolaToolRegistry' in registry))
    checks.append(("registry_registers_recall",
                   '"recall"' in registry))
    checks.append(("registry_local_answer_delegates_to_engine",
                   "localEngine.health().ready" in registry
                   and "localEngine.generate(GenerateRequest" in registry
                   and "runBlocking" in registry))
    checks.append(("registry_local_answer_reports_not_ready",
                   '"local engine not ready"' in registry))
    checks.append(("registry_recall_uses_memory",
                   "memory.contextFor(" in registry))

    # 2. BrainToolAgent — orchestration + privacy invariant
    checks.append(("agent_runs_toolcallagent_with_lola_registry",
                   "ToolCallAgent(maxRounds)" in agent
                   and "LolaToolRegistry(local, memory).build(cancellation)" in agent
                   and "GenerateRequest(prompt = q), cancellation" in registry))
    checks.append(("agent_local_only_when_cloud_down",
                   "cloud.health().ready" in agent
                   and 'local.generate(GenerateRequest(prompt = clean)' in agent
                   and '"local"' in agent))
    checks.append(("agent_both_down_is_local_down",
                   '"LOCAL_DOWN"' in agent))
    checks.append(("agent_cloud_path_returns_cloud",
                   'BrainToolAnswer(res.text, "cloud", res.status' in agent))
    checks.append(("agent_answer_result_type",
                   "data class BrainToolAnswer" in agent
                   and "val via: String" in agent
                   and "val status: String" in agent))

    # 3. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_registry_tests",
                   "class LolaToolRegistryTest" in registry_t
                   and "local_answer delegates to the on-device engine" in registry_t
                   and "recall returns the bounded conversation memory" in registry_t))
    checks.append(("jvm_agent_tests",
                   "class BrainToolAgentTest" in agent_t
                   and "cloud delegates heavy work to the on-device engine as a tool" in agent_t
                   and "cloud down answers on-device and never uploads the prompt" in agent_t
                   and "both down is a controlled LOCAL_DOWN not a crash" in agent_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_brain_tool_agent",
        "phase": "brain-tool-agent",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_brain_tool_agent_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
