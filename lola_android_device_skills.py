#!/usr/bin/env python3
"""On-device skill learning gate (source-level; the "train deeper" slice).

Context: the ChatGPT-Brain infographic (2026-10-15) lists "LEARNING (Limited)"
as the core model's honest boundary — "I don't learn permanently from every
chat". lola's answer to that boundary is the P10/P11 cognitive stack: compile
COMPETENCE (conditions, diagnosis, recovery, steps) from episodes, then reuse
it with the intelligence channels sealed. This slice mirrors P10 to the
Android app layer so the on-device brain can TRAIN and REUSE skills:

  - brain/DeviceSkill: the P10 CandidateSkill mirror — compile (common
    structure -> discriminating conditions -> unanimous recovery -> steps)
    and run (applied / condition_not_met / unobserved / incomplete /
    domain_mismatch). Deterministic, fail-closed, pure JVM.
  - brain/SkillStore: on-device persistence in the app's private files dir
    (episodes + compiled skills), deterministic serialization, controlled
    empty on corrupt input — competence that survives the session.
  - brain/LolaToolRegistry: gains learn_episode / compile_skill / run_skill
    when a SkillStore is provided; with none, EXACTLY the two pre-change
    tools (byte-identical tools[] — the #206 gate stays green).
  - brain/BrainToolAgent: optional skills param threads the store into the
    registry (named arg — the 3rd registry param is a DEFAULTED memory, so a
    3-arg positional call would bind the store onto it).
  - runtime/LolaRuntimeController: optional skills param; the no-store path
    keeps the gate-pinned BrainToolAgent(cloud, local).answer(clean, token,
    onEvent) construction.
  - MainActivity: the composition root builds the SkillStore from filesDir
    (the only place that owns it).

What this gate proves deterministically (stdlib, 0 model calls):
  1. DeviceSkill — the P10 compile shape (conditions/diagnosis/steps) and
     the run result reasons; fail-closed statuses.
  2. SkillStore — remember/skills/episodes surface + File-based store.
  3. Registry — the three learning tools registered only behind the store
     param; the two pre-change tools unchanged.
  4. BrainToolAgent — the store threads into the registry by name.
  5. Controller + MainActivity — the store is injected at the composition
     root; the pinned no-store construction survives.
  6. JVM tests exist (DeviceSkillTest — the P10 parity + tool + store
     round-trip suite; executed in the Android APK job, no local SDK).

Usage: python3 lola_android_device_skills.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_device_skills_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    skill = _read(main / "brain/DeviceSkill.kt")
    store = _read(main / "brain/SkillStore.kt")
    registry = _read(main / "brain/LolaToolRegistry.kt")
    agent = _read(main / "brain/BrainToolAgent.kt")
    controller = _read(main / "runtime/LolaRuntimeController.kt")
    activity = _read(main / "MainActivity.kt")
    skill_t = _read(test / "brain/DeviceSkillTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. DeviceSkill — the P10 compile mirror
    checks.append(("skill_episode_and_shape",
                   "data class SkillEpisode" in skill
                   and "data class DeviceSkill" in skill
                   and "data class DeviceSkillStep" in skill
                   and "data class DeviceSkillRunResult" in skill
                   and 'val SUCCESS = setOf("SUCCESS")' in skill
                   and 'val FAILURE = setOf("FAILED", "FALSIFIED")' in skill))
    checks.append(("skill_compile_common_and_conditions",
                   "fun compile(episodes: List<SkillEpisode>, domain: String): DeviceSkill" in skill
                   and '"INCOMPLETE"' in skill
                   and "successes.size < 2" in skill))
    checks.append(("skill_run_reasons",
                   '"domain_mismatch"' in skill
                   and '"unobserved"' in skill
                   and '"condition_not_met"' in skill
                   and '"applied"' in skill))
    checks.append(("skill_steps_check_diagnose_recover",
                   'DeviceSkillStep("check"' in skill
                   and 'DeviceSkillStep("diagnose"' in skill
                   and 'DeviceSkillStep("recover"' in skill))

    # 2. SkillStore — on-device persistence
    checks.append(("store_file_backed",
                   "class SkillStore(private val root: File)" in store
                   and '"episodes.json"' in store
                   and '"skills.json"' in store))
    checks.append(("store_surface",
                   "fun remember(episodes: List<SkillEpisode>)" in store
                   and "fun episodes(): List<SkillEpisode>" in store
                   and "fun saveSkill(skill: DeviceSkill)" in store
                   and "fun skills(): List<DeviceSkill>" in store
                   and "fun skill(domain: String): DeviceSkill?" in store))
    checks.append(("store_corrupt_is_controlled_empty",
                   "catch (e: Exception)" in store
                   and "emptyList()" in store))

    # 3. Registry — the three learning tools behind the store param
    checks.append(("registry_optional_store_param",
                   "private val skills: SkillStore? = null" in registry))
    checks.append(("registry_learning_tools",
                   '"learn_episode"' in registry
                   and '"compile_skill"' in registry
                   and '"run_skill"' in registry
                   and "skills?.let { store ->" in registry))
    checks.append(("registry_two_prechange_tools_unchanged",
                   '"local_answer"' in registry
                   and '"recall"' in registry
                   and "memory.contextFor(" in registry))

    # 4. BrainToolAgent — store threads into the registry by name
    checks.append(("agent_optional_skills_param",
                   "private val skills: SkillStore? = null" in agent))
    checks.append(("agent_threads_store_into_registry",
                   "if (skills == null)" in agent
                   and "LolaToolRegistry(local, memory).build()" in agent
                   and "LolaToolRegistry(local, memory = memory, skills = skills).build()" in agent))

    # 5. Controller + MainActivity — composition-root injection
    checks.append(("controller_optional_skills_param",
                   "private val skills: com.msa.lola.brain.SkillStore? = null" in controller))
    checks.append(("controller_pinned_no_store_construction",
                   "BrainToolAgent(cloud, local).answer(clean, token, onEvent)" in controller
                   and "BrainToolAgent(cloud, local, memory = agentMemory, skills = skills)" in controller))
    checks.append(("activity_builds_store_from_filesdir",
                   "SkillStore(File(filesDir, \"skills\"))" in activity
                   and ("LolaRuntimeController(localEngine, skills = skillStore)" in activity
                        or "LolaRuntimeController(localEngine, skills = skillStore," in activity)))

    # 6. JVM tests exist
    checks.append(("jvm_device_skill_tests",
                   "class DeviceSkillTest" in skill_t
                   and "compiles conditions diagnosis and recovery from episodes" in skill_t
                   and "runs compiled skill applied condition-not-met and unobserved" in skill_t
                   and "fails closed with fewer than two successes" in skill_t
                   and "store round-trips episodes and skills deterministically" in skill_t
                   and "learn compile and run through the tools with no inference" in skill_t
                   and "no store keeps exactly the two pre-change tools" in skill_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_device_skills",
        "phase": "device-skills",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_device_skills_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
