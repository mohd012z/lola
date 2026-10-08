"""P46 — Android CEE / LCF Runtime integration (thread P19F).

Python-side proof:
 1. run the source gate against the real tree (must pass, 0 model calls);
 2. mirror the CEE causal tracer in pure Python and prove the P17 fail-closed
    invariant (ROOT_CAUSE / CYCLE / AMBIGUOUS / DEPTH_LIMIT / UNKNOWN) against
    the same graphs the Kotlin operator handles — the "no guess" rule is the
    load-bearing behavior of the CEE, so it is checked independently of the
    Android build.
"""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run_gate():
    out = subprocess.run(
        [sys.executable, str(ROOT / "lola_android_cee_integration.py"), str(ROOT)],
        capture_output=True, text=True,
    )
    return out


# ── a Python mirror of CeeOperators.causalTraceUpstream (P17 semantics) ──────
def causal_trace(store, failed, abnormal, max_depth=32):
    """store: {entity: {predicate: [(target, evidence, state), ...]}}"""
    chain = [failed]
    evidence = []
    seen = {failed}
    current = failed
    for _ in range(max_depth):
        deps = [
            r for (pred, rs) in store.get(current, {}).items() if pred == "DEPENDS_ON"
            for r in rs if r[2] == "VALIDATED"
        ]
        if not deps:
            return ("UNKNOWN", None, chain, sorted(set(evidence)))
        if len(deps) != 1:
            return ("AMBIGUOUS", None, chain, sorted(set(evidence)))
        target, ev, _ = deps[0]
        evidence.append(ev)
        current = target
        if current in seen:
            return ("CYCLE", None, chain, sorted(set(evidence)))
        seen.add(current)
        chain.append(current)
        if abnormal.get(current):
            return ("ROOT_CAUSE", current, chain, sorted(set(evidence)))
    return ("DEPTH_LIMIT", None, chain, sorted(set(evidence)))


def diag_store():
    return {
        "power": {"DEPENDS_ON": [("breaker", "ev-1", "VALIDATED")],
                  "BELONGS_TO": []},
        "breaker": {"BELONGS_TO": [("power", "ev-2", "VALIDATED")]},
    }


def test_gate_passes_on_real_tree():
    out = run_gate()
    assert out.returncode == 0, out.stdout + out.stderr
    import json
    data = json.loads(out.stdout)
    assert data["passed"] is True
    assert data["model_calls"] == 0
    assert data["checks_passed"] == data["checks_total"]


def test_root_cause_found():
    status, root, chain, evidence = causal_trace(diag_store(), "power", {"breaker": True})
    assert status == "ROOT_CAUSE"
    assert root == "breaker"
    assert chain == ["power", "breaker"]
    assert evidence == ["ev-1"]


def test_unknown_when_no_dependency():
    store = {"solo": {}}
    status, root, _, _ = causal_trace(store, "solo", {})
    assert status == "UNKNOWN"
    assert root is None


def test_ambiguous_when_multiple_validated():
    store = {"a": {"DEPENDS_ON": [("b", "e1", "VALIDATED"), ("c", "e2", "VALIDATED")]}}
    status, root, _, _ = causal_trace(store, "a", {})
    assert status == "AMBIGUOUS"
    assert root is None  # v0.1 does NOT guess between b and c


def test_cycle_fails_closed():
    store = {
        "a": {"DEPENDS_ON": [("b", "e1", "VALIDATED")]},
        "b": {"DEPENDS_ON": [("a", "e2", "VALIDATED")]},
    }
    status, root, _, _ = causal_trace(store, "a", {})
    assert status == "CYCLE"
    assert root is None


def test_non_validated_edges_are_ignored():
    # a FALSIFIED dependency must not extend the trace (state filter)
    store = {"a": {"DEPENDS_ON": [("b", "e1", "FALSIFIED")]}}
    status, _, _, _ = causal_trace(store, "a", {})
    assert status == "UNKNOWN"


def test_depth_limit():
    # a long linear chain exceeds the default depth
    store = {}
    n = 40
    for i in range(n):
        store[f"n{i}"] = {"DEPENDS_ON": [(f"n{i+1}", f"e{i}", "VALIDATED")]}
    status, root, _, _ = causal_trace(store, "n0", {}, max_depth=32)
    assert status == "DEPTH_LIMIT"
    assert root is None


def test_abnormal_only_counts_validated_path():
    # the abnormal node must be ON the validated dependency path
    store = diag_store()
    # breaker is normal → walk ends at breaker (no further deps) → UNKNOWN
    status, root, _, _ = causal_trace(store, "power", {})
    assert status == "UNKNOWN"
    assert root is None


if __name__ == "__main__":
    import pytest
    sys.exit(pytest.main([__file__, "-q"]))
