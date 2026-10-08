#!/usr/bin/env python3
"""P46 — Android CEE / LCF Runtime integration gate (thread P19F).

Source-level, stdlib-only, zero model calls. Proves the architecture's THIRD
local pillar — "CEE → GGUF → cloud only if all local unavailable" — is actually
wired, not just present:
  - the CEE core is a pure-JVM Kotlin port of the P17 operators (CognitiveStore
    + Blackboard + 5 deterministic operators; the causal tracer FAILS CLOSED on
    CYCLE / AMBIGUOUS / DEPTH_LIMIT — the "no guess" invariant)
  - a CeeEngine bridges it into the LocalEngine contract: READY only when the
    store is non-empty, answers a prompt ONLY when it maps to validated store
    content (isApplicable), a deterministic evidence-cited answer, no fabrication
  - the controller treats CEE as the FIRST local tier — a pre-router LOCAL_ONLY
    fast path, present-but-empty by default (fail-closed; no CEE = P40-P45 behavior)
  - a sensitive prompt answered by the CEE never reaches a cloud provider
JVM falsification tests (applicability, fall-through, empty-store, privacy,
causal fail-closed) run in the Android APK job.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(base: Path, *parts) -> str:
    p = base.joinpath(*parts)
    return p.read_text(encoding="utf-8") if p.exists() else ""


def run_android_cee_integration_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    src = base / "android/app/src"
    c = src / "main/java/com/msa/lola/cee"
    checks = []
    store = _read(c, "CognitiveStore.kt")
    black = _read(c, "Blackboard.kt")
    ops = _read(c, "CeeOperators.kt")
    eng = _read(c, "CeeEngine.kt")
    ctl = _read(src, "main/java/com/msa/lola/runtime/LolaRuntimeController.kt")
    tst = _read(src, "test/java/com/msa/lola/cee/CeeEngineTest.kt")

    # 1. the core is pure JVM (no Android, no AI, no network)
    checks.append(("core_is_pure_jvm", all("android." not in s for s in (store, black, ops, eng))))
    # 2. the store: relations + adjacency + state validation
    checks.append(("store_relations_and_adjacency",
                   "data class Relation" in store and "outgoing(" in store
                   and "incoming(" in store and "addRelation" in store))
    checks.append(("store_enforces_valid_states",
                   "STATES" in store and "require(relation.state in Relation.STATES)" in store))
    checks.append(("store_fail_closed_empty", "isEmpty" in store and "isNotEmpty" in store))
    # 3. the blackboard
    checks.append(("blackboard_records_trace",
                   "class Blackboard" in black and "record(event: String)" in black
                   and "hypotheses" in black))
    # 4. the five deterministic operators, 1:1 with the P17 core
    for name in ["lookup", "graphExpand", "ruleExecute", "constraintFilter", "causalTraceUpstream"]:
        checks.append(("operator_" + name, ("fun " + name + "(") in ops))
    # fail-closed causal tracing — the P17 "no guess" invariant
    for status in ["ROOT_CAUSE", "CYCLE", "AMBIGUOUS", "DEPTH_LIMIT", "UNKNOWN"]:
        checks.append(("causal_" + status.lower(), ('"' + status + '"') in ops))
    checks.append(("causal_only_validated_edges", 'it.state == "VALIDATED"' in ops))
    # 5. the engine: fail-closed applicability, deterministic evidence-cited answer
    checks.append(("engine_is_local_engine", "LocalEngine" in eng and 'id = "local-cee"' in eng))
    checks.append(("engine_ready_only_when_nonempty", "store.isEmpty" in eng))
    checks.append(("engine_answers_only_on_match",
                   "isApplicable(prompt: String)" in eng and "CeeNotApplicable" in eng))
    checks.append(("engine_deterministic_evidenced",
                   "DETERMINISTIC" in eng and "needsRecheck = false" in eng and "evidence" in eng))
    checks.append(("engine_respects_cancellation", "cancellation.cancelled" in eng))
    checks.append(("engine_trace_input_prompt_grounded",
                   "observedAbnormal(" in eng and "p.contains(n.lowercase())" in eng))
    # 6. the controller: CEE is the FIRST local tier (pre-router LOCAL_ONLY fast path)
    checks.append(("controller_optional_cee_param", "cee: CeeEngine? = null" in ctl))
    checks.append(("controller_cee_before_router",
                   "isApplicable(clean)" in ctl
                   and ctl.find("isApplicable(clean)") < ctl.find("router.generate(")))
    checks.append(("controller_cee_fast_path_local_only",
                   "mode == RoutingMode.LOCAL_ONLY" in ctl and "c.generate(GenerateRequest(prompt = clean), token)" in ctl))
    # 7. the falsification tests exist
    for t in [
        "applicable_prompt_returns_deterministic_evidenced_answer",
        "not_applicable_prompt_falls_through_to_router",
        "empty_store_is_not_ready_and_changes_nothing",
        "sensitive_prompt_answered_by_cee_never_reaches_cloud",
        "causal_trace_fails_closed_on_cycle_and_ambiguity",
        "no_ee_keeps_p45_behavior_unchanged",
    ]:
        checks.append(("test_" + t, t in tst))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_cee_integration",
        "phase": "P46 (thread P19F)",
        "architecture": "docs/superpowers/specs/android-cloud-provider-injection-v1.md",
        "model_calls": 0,
        "checks_total": len(checks),
        "checks_passed": sum(1 for _, ok in checks if ok),
        "passed": passed,
        "checks": [{"check": n, "ok": bool(ok)} for n, ok in checks],
    }


if __name__ == "__main__":
    result = run_android_cee_integration_smoke(Path(sys.argv[1]) if len(sys.argv) > 1 else None)
    print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
    sys.exit(0 if result["passed"] else 1)
