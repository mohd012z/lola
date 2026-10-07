"""North-star decisive experiment tests (thread section 24).

The capstone: train 20 verified episodes -> compile -> remove internet/
external AI/GGUF -> 20 unseen problems -> honest scorecard where
FALSE-SOLVED must stay extremely low. Builds on P11 (gate + learn_once),
P10 (compile/run/transfer), P12 (packed graph + bytecode).
"""
import json

import pytest

from lola_decisive_experiment import (
    training_episodes, test_problems, decisive_experiment,
    _run_problem, _skill_graph, _truth_pairs, _count_by,
    TestProblem, ExperimentMetrics,
)
from lola_learn_once import IntelligenceGate


# --- corpus shapes -----------------------------------------------------------
def test_training_corpus_is_20_distinct_verified_episodes():
    eps = training_episodes()
    assert len(eps) == 20
    assert len({e["episode_id"] for e in eps}) == 20
    from collections import Counter
    outcomes = Counter(e["outcome"] for e in eps)
    assert set(outcomes) == {"SUCCESS", "FAILED"}
    # each domain has >=2 successes (enough to compile) and >=1 failure
    for dom in ("power", "network", "cooling"):
        d = [e for e in eps if e["domain"] == dom]
        assert sum(1 for e in d if e["outcome"] == "SUCCESS") >= 2
        assert any(e["outcome"] == "FAILED" for e in d)


def test_test_set_is_20_problems_5_per_variant():
    probs = test_problems()
    assert len(probs) == 20
    from collections import Counter
    c = Counter(p.variant for p in probs)
    for v in ("structural", "renamed", "topology", "counterexample"):
        assert c[v] == 5, f"variant {v}: {c[v]} != 5"
    # 15 should be solved, 5 should be declined
    assert sum(1 for p in probs if p.expect == "applied") == 15
    assert sum(1 for p in probs if p.expect == "declined") == 5
    # at least one honest-unknown (missing key) problem exists
    assert any(p.expect == "declined" and len(p.observations) < 3 for p in probs)


# --- the experiment ----------------------------------------------------------
def test_experiment_full_pass_scorecard():
    r = decisive_experiment()
    assert r["passed"] is True
    m = r["metrics"]
    assert m["solution_accuracy"] == 1.0
    assert m["causal_accuracy"] == 1.0
    assert m["evidence_correctness"] == 1.0
    assert m["false_solved"] == 0
    assert m["false_declined"] == 0
    assert m["unknowns"] >= 1            # the honest UNKNOWN is present & right
    assert m["neural_calls"] == 0
    assert m["network_calls"] == 0
    assert m["gguf_calls"] == 0
    assert m["test_intelligence_calls_zero"] is True


def test_training_used_intelligence_then_sealed():
    r = decisive_experiment()
    t = r["training"]
    assert t["episodes"] == 20
    assert t["intelligence_calls_during_training"] == 3   # one per domain
    assert t["gate_sealed_after_training"] is True
    # north-star wording present
    assert "false-solved" in r["north_star"]


def test_p12_roundtrip_all_domains():
    r = decisive_experiment()
    assert set(r["p12_roundtrip"]) == {"power", "network", "cooling"}
    for rt in r["p12_roundtrip"].values():
        assert rt["graph_roundtrip_lossless"] is True
        assert rt["conditions_reconstructed"] is True
        assert rt["bytecode_vm_matches_skill"] is True
        assert rt["bytecode_vm_mismatches"] == 0


def test_deterministic_across_runs():
    a = decisive_experiment()
    b = decisive_experiment()
    for r in (a, b):
        m = dict(r["metrics"])
        m.pop("ram_peak_kb"); m.pop("ram_delta_kb"); m.pop("latency_ms")
        r["metrics"] = m
    assert a == b


def test_metrics_are_json_serializable():
    r = decisive_experiment()
    s = json.dumps(r, sort_keys=True)
    assert "NORTH-STAR-DECISIVE-EXPERIMENT" in s


# --- per-problem semantics ---------------------------------------------------
def _skills():
    from lola_knowledge_compiler import compile_knowledge
    from lola_learn_once import learn_once
    skills = {}
    for dom in ("power", "network", "cooling"):
        sub = [e for e in training_episodes() if e["domain"] == dom]
        g = IntelligenceGate()
        art = learn_once(sub, gate=g, engine=lambda w: "CLAIM: x", domain=dom)
        skills[dom] = art.skill
    return skills


def test_counterexample_is_declined_not_false_solved():
    sk = _skills()
    probs = {p.problem_id: p for p in test_problems()}
    for pid in ("tc-p0", "tc-n0", "tc-c0", "tc-p1"):
        v = _run_problem(sk[probs[pid].source_domain], probs[pid])
        assert v.fired is False, f"{pid} false-solved"
        assert v.correct is True


def test_missing_key_is_honest_unknown_not_solve():
    sk = _skills()
    probs = {p.problem_id: p for p in test_problems()}
    p = probs["tc-u0"]
    v = _run_problem(sk[p.source_domain], p)
    assert v.fired is False and v.reason == "unobserved"
    assert v.correct is True


def test_renamed_problem_transfers_with_key_and_value_maps():
    sk = _skills()
    probs = {p.problem_id: p for p in test_problems()}
    p = probs["tr-c0"]
    v = _run_problem(sk[p.source_domain], p)
    assert v.fired is True and v.reason == "transferred"
    assert v.transfer_keys == len(p.name_map or {}) + len(p.value_map or {}) == 4
    assert v.causal_correct is True
    assert v.diagnosis is not None and v.diagnosis.startswith("valve_ctrl:")


def test_topology_problem_extra_downstream_key_still_solved():
    sk = _skills()
    probs = {p.problem_id: p for p in test_problems()}
    for pid in ("tt-p0", "tt-n0", "tt-c0"):
        p = probs[pid]
        v = _run_problem(sk[p.source_domain], p)
        assert v.fired is True and v.correct is True


def test_truth_pairs_parser():
    assert _truth_pairs("power: breaker_state=tripped; load_present=True") == \
        [("breaker_state", "tripped"), ("load_present", "True")]
    assert _truth_pairs("no separator") == []


def test_skill_graph_is_lossless_source():
    from lola_mobile_opt import pack_graph, unpack_graph
    sk = _skills()
    for dom in ("power", "network", "cooling"):
        nodes, edges = _skill_graph(sk[dom])
        gn, ge = unpack_graph(pack_graph(nodes, edges))
        assert list(gn) == list(nodes) and list(ge) == list(edges)


def test_metrics_defaults():
    m = ExperimentMetrics()
    assert m.solution_accuracy == 0.0
    assert m.false_solved_rate == 0.0
    assert m.causal_accuracy == 1.0   # vacuous but defined
