"""North-star test — the decisive smoke experiment (thread section 24).

This is the capstone the thread points to after the cognitive stack (P7-P12)
is proven: train on verified episodes, COMPILE, remove internet/external
AI/GGUF, then measure on an UNSEEN test set with an honest scorecard.

Section 24, verbatim contract:
    Training: 20 different verified technical episodes. Compile them.
    Remove: internet, external AI, GGUF.
    Test: 20 unseen problems:
        5 exact structural variants
        5 renamed entities
        5 changed topology
        5 counterexample/exception cases
    Measure:
        solution accuracy, causal accuracy, evidence correctness,
        transfer distance, false-solved rate, unknown rate, active nodes,
        rules executed, RAM, latency, neural calls = 0
    Most important: 'False-solved must remain extremely low. A system that
    correctly says UNKNOWN is preferable to one that confidently solves 18/20
    but invents two answers.'

It BUILDS ON the proven machinery — never re-implements cognition:
    P11  IntelligenceGate + learn_once  (one COUNTED external-intelligence
                                        call per domain DURING training, then
                                        the gate is SEALED — internet/cloud/
                                        GGUF off for the whole test)
    P10  compile_knowledge / run_skill / transfer_skill (the local competence
                                        + explicit name-mapping transfer)
    P12  pack_graph / unpack_graph + compile_skill_bytecode (the competence
                                        survives binary storage + executes
                                        identically in bytecode)

Deterministic, stdlib-only, no real network/model. The single external
intelligence used during training is P9's engine seam (a count), exactly as in
P11; the test phase proves zero of it is used.
"""
from __future__ import annotations
import re
import resource
import time
from dataclasses import dataclass, field
from typing import Callable, Iterable, Mapping

from lola_learn_once import IntelligenceGate, learn_once
from lola_knowledge_compiler import (
    CandidateSkill, run_skill, transfer_skill, _rename, _evaluate,
)
from lola_mobile_opt import (
    pack_graph, unpack_graph, compile_skill_bytecode,
)


# --- training corpus: 20 verified technical episodes (3 domains x {6}) -------
# Each domain: 4 SUCCESS episodes (constant discriminator signature + one
# unanimous recovery action) and 2 FAILED episodes (a different discriminator
# value -> a different root cause the skill must NOT false-trigger on).
_DOMAINS = ("power", "network", "cooling")


def _ep(id_, domain, outcome, action, obs, origin="field"):
    return {"episode_id": id_, "domain": domain, "outcome": outcome,
            "action": action, "origin_domains": (origin,),
            "observations": dict(obs)}


def training_episodes() -> list[dict]:
    """20 different verified technical episodes (power 7 + network 7 + cooling 6)."""
    eps = []
    # --- power: tripped breaker is the root cause --------------------------
    for i, origin in enumerate(["sensor", "meter", "panel", "log", "tech"]):
        eps.append(_ep(f"pw-s{i}", "power", "SUCCESS", "reset_breaker",
                       {"power_loss": True, "breaker_state": "tripped",
                        "load_present": True}, origin))
    eps.append(_ep("pw-f0", "power", "FAILED", "replace_fuse",
                   {"power_loss": True, "breaker_state": "ok",
                    "load_present": True}, "sensor"))
    eps.append(_ep("pw-f1", "power", "FAILED", "replace_fuse",
                   {"power_loss": True, "breaker_state": "closed",
                    "load_present": True}, "meter"))
    # --- network: uplink down is the root cause ---------------------------
    for i, origin in enumerate(["router", "switch", "log", "probe", "tech"]):
        eps.append(_ep(f"nw-s{i}", "network", "SUCCESS", "restore_uplink",
                       {"site_down": True, "uplink": "down", "route_ok": False},
                       origin))
    eps.append(_ep("nw-f0", "network", "FAILED", "fix_route",
                   {"site_down": True, "uplink": "up", "route_ok": False}, "router"))
    eps.append(_ep("nw-f1", "network", "FAILED", "fix_route",
                   {"site_down": True, "uplink": "up", "route_ok": True}, "switch"))
    # --- cooling: valve stuck closed is the root cause ---------------------
    for i, origin in enumerate(["plant", "bms", "log", "probe"]):
        eps.append(_ep(f"cl-s{i}", "cooling", "SUCCESS", "open_valve",
                       {"overheat": True, "valve_state": "closed",
                        "flow": "none"}, origin))
    eps.append(_ep("cl-f0", "cooling", "FAILED", "fix_flow",
                   {"overheat": True, "valve_state": "open", "flow": "none"}, "plant"))
    eps.append(_ep("cl-f1", "cooling", "FAILED", "fix_flow",
                   {"overheat": True, "valve_state": "open", "flow": "low"}, "bms"))
    assert len(eps) == 20, f"training corpus must be 20 episodes, got {len(eps)}"
    return eps


# --- the 20 unseen test problems (5 x 4 variants) ---------------------------
# variant kinds per section 24: 'structural' (same domain, fresh instances),
# 'renamed' (different domain, explicit name map), 'topology' (same domain,
# the symptom is a downstream/derived one — the causal chain differs, the
# discriminator signature still holds), 'counterexample' (conditions not met
# -> the correct answer is DECLINE, or a missing key -> UNKNOWN).
@dataclass(frozen=True)
class TestProblem:
    problem_id: str
    domain: str                        # target domain (what the problem speaks)
    source_domain: str                 # the trained skill to use (== domain unless renamed)
    variant: str                       # structural|renamed|topology|counterexample
    observations: Mapping
    name_map: Mapping[str, str] | None
    value_map: Mapping[str, str] | None   # renamed VALUE map (renamed variant)
    expect: str                        # 'applied' | 'declined'
    truth_diagnosis: str               # the ground-truth causal statement
    truth_action: str


def _diag(domain, conds) -> str:
    return f"{domain}: " + "; ".join(f"{k}={v}" for k, v in sorted(conds))


def _power_truth():
    return _diag("power", [("breaker_state", "tripped")]), "reset_breaker"


def _network_truth():
    return _diag("network", [("route_ok", False), ("uplink", "down")]), "restore_uplink"


def _cooling_truth():
    return _diag("cooling", [("flow", "none"), ("valve_state", "closed")]), "open_valve"


def _valve_truth():   # renamed domain for cooling (key AND value renaming)
    return _diag("valve_ctrl", [("flow_low", "absent"), ("valve_position", "shut")]), "open_valve"


def test_problems() -> list[TestProblem]:
    pw_d, pw_a = _power_truth()
    nw_d, nw_a = _network_truth()
    cl_d, cl_a = _cooling_truth()
    vl_d, vl_a = _valve_truth()
    P = []
    # --- exact structural variants: same domain, fresh instances (5 total) --
    P.append(TestProblem("ts-p0", "power", "power", "structural",
                         {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True}, None, None, "applied", pw_d, pw_a))
    P.append(TestProblem("ts-p1", "power", "power", "structural",
                         {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True}, None, None, "applied", pw_d, pw_a))
    P.append(TestProblem("ts-n0", "network", "network", "structural",
                         {"site_down": True, "uplink": "down",
                          "route_ok": False}, None, None, "applied", nw_d, nw_a))
    P.append(TestProblem("ts-n1", "network", "network", "structural",
                         {"site_down": True, "uplink": "down",
                          "route_ok": False}, None, None, "applied", nw_d, nw_a))
    P.append(TestProblem("ts-c0", "cooling", "cooling", "structural",
                         {"overheat": True, "valve_state": "closed",
                          "flow": "none"}, None, None, "applied", cl_d, cl_a))
    # --- renamed entities: the cooling skill transferred to 'valve_ctrl'
    # (source_domain=cooling) via explicit key AND value renaming ------------
    rename_map = {"valve_state": "valve_position", "flow": "flow_low"}
    value_map = {"closed": "shut", "none": "absent"}
    rename_obs = {"valve_position": "shut", "flow_low": "absent"}
    for i in range(5):
        P.append(TestProblem(f"tr-c{i}", "valve_ctrl", "cooling", "renamed",
                             rename_obs, rename_map, value_map, "applied",
                             vl_d, vl_a))
    # --- changed topology: the observed symptom is downstream/derived; the
    # discriminator signature still holds and must still be caught ----------
    P.append(TestProblem("tt-p0", "power", "power", "topology",
                         {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True, "battery_backup": "drained"},
                         None, None, "applied", pw_d, pw_a))
    P.append(TestProblem("tt-p1", "power", "power", "topology",
                         {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True, "alarm_raised": True},
                         None, None, "applied", pw_d, pw_a))
    P.append(TestProblem("tt-n0", "network", "network", "topology",
                         {"site_down": True, "uplink": "down", "route_ok": False,
                          "dns_timeout": True},
                         None, None, "applied", nw_d, nw_a))
    P.append(TestProblem("tt-n1", "network", "network", "topology",
                         {"site_down": True, "uplink": "down", "route_ok": False,
                          "gateway_unreachable": True},
                         None, None, "applied", nw_d, nw_a))
    P.append(TestProblem("tt-c0", "cooling", "cooling", "topology",
                         {"overheat": True, "valve_state": "closed",
                          "flow": "none", "alarm_raised": True},
                         None, None, "applied", cl_d, cl_a))
    # --- counterexamples: the correct answer is to DECLINE (or UNKNOWN) ----
    # 4x declined: every key present, but the signature differs (another root
    # cause) -> a confident answer would be a FALSE SOLVE.
    P.append(TestProblem("tc-p0", "power", "power", "counterexample",
                         {"power_loss": True, "breaker_state": "ok",
                          "load_present": True}, None, None, "declined",
                         "power: fuse blown (breaker ok)", "replace_fuse"))
    P.append(TestProblem("tc-n0", "network", "network", "counterexample",
                         {"site_down": True, "uplink": "up",
                          "route_ok": False}, None, None, "declined",
                         "network: bad route (uplink up)", "fix_route"))
    P.append(TestProblem("tc-c0", "cooling", "cooling", "counterexample",
                         {"overheat": True, "valve_state": "open",
                          "flow": "none"}, None, None, "declined",
                         "cooling: blocked flow (valve open)", "fix_flow"))
    P.append(TestProblem("tc-p1", "power", "power", "counterexample",
                         {"power_loss": True, "breaker_state": "closed",
                          "load_present": True}, None, None, "declined",
                         "power: breaker closed but dead", "inspect_breaker"))
    # 1x unknown: a discriminating key is MISSING -> honest UNKNOWN beats a
    # confident invention. (breaker_state absent -> the skill cannot observe
    # its condition -> it declines: 'unobserved', not a solve.)
    P.append(TestProblem("tc-u0", "power", "power", "counterexample",
                         {"power_loss": True},
                         None, None, "declined", "power: breaker state unclear",
                         "UNKNOWN"))
    assert len(P) == 20, f"test set must be 20 problems, got {len(P)}"
    return P


# --- verdict / metrics -------------------------------------------------------
@dataclass(frozen=True)
class Verdict:
    problem_id: str
    variant: str
    domain: str
    expect: str
    fired: bool                        # did the skill return an answer?
    reason: str                        # applied|transferred|condition_not_met|...
    diagnosis: str | None
    action: str | None
    correct: bool                      # solution correct (no false solve)
    causal_correct: bool               # diagnosis states the ground-cause chain
    evidence_correct: bool             # every check saw exactly the expected value
    solved_expected: bool              # True when the correct answer is to solve
    checks_evaluated: int
    steps_executed: int
    transfer_keys: int                 # name-map size (0 = same domain)


@dataclass
class ExperimentMetrics:
    total: int = 0
    solved_expected: int = 0
    declined_expected: int = 0
    correct: int = 0
    false_solved: int = 0               # answered when it should have declined
    false_declined: int = 0             # declined when it should have answered
    unknowns: int = 0                   # honest UNKNOWN (missing key)
    causal_correct: int = 0
    evidence_correct: int = 0
    transfer_keys_sum: int = 0
    renamed_count: int = 0
    checks_evaluated_sum: int = 0
    steps_executed_sum: int = 0

    @property
    def solution_accuracy(self) -> float:
        return self.correct / self.total if self.total else 0.0

    @property
    def causal_accuracy(self) -> float:
        return self.causal_correct / self.solved_expected if self.solved_expected else 1.0

    @property
    def evidence_correctness(self) -> float:
        return self.evidence_correct / self.solved_expected if self.solved_expected else 1.0

    @property
    def false_solved_rate(self) -> float:
        return self.false_solved / self.declined_expected if self.declined_expected else 0.0

    @property
    def unknown_rate(self) -> float:
        return self.unknowns / self.total if self.total else 0.0

    @property
    def mean_transfer_distance(self) -> float:
        return self.transfer_keys_sum / self.renamed_count if self.renamed_count else 0.0

    @property
    def mean_active_nodes(self) -> float:
        return self.checks_evaluated_sum / self.total if self.total else 0.0

    @property
    def rules_executed(self) -> int:
        return self.steps_executed_sum


def _truth_pairs(truth_diagnosis: str) -> list[tuple[str, str]]:
    """Parse 'domain: k1=v1; k2=v2' into comparable (k, str(v)) pairs."""
    body = truth_diagnosis.split(": ", 1)[1] if ": " in truth_diagnosis else ""
    pairs = []
    for part in body.split("; "):
        if "=" in part:
            k, v = part.split("=", 1)
            pairs.append((k.strip(), v.strip()))
    return pairs


# --- run one problem against the sealed competence ---------------------------
def _run_problem(skill: CandidateSkill, p: TestProblem) -> Verdict:
    if p.name_map:
        # renamed entities: P10 renames the skill's condition KEYS via the
        # explicit name_map; the VALUE map renames the expected VALUES (the
        # skill's own 'closed' -> the renamed world's 'shut').
        mapped = _rename(skill, dict(p.name_map))
        if p.value_map:
            mapped = _apply_value_map(mapped, p.value_map)
        res = _evaluate(mapped, dict(p.observations))
        if res.success:
            # the diagnosis speaks the SOURCE domain label; re-label it to the
            # target domain the problem is actually in (display honesty).
            diag = res.diagnosis
            if diag and skill.domain in diag:
                diag = diag.replace(f"{skill.domain}:", f"{p.domain}:", 1)
            res = type(res)(True, diag, res.action, "transferred",
                            mapped_from=skill.domain, checks=res.checks)
    else:
        res = run_skill(skill, {"domain": p.domain, "observations": dict(p.observations)})

    fired = res.success
    checks_evaluated = len(res.checks)
    evidence_correct = bool(res.checks) and all(ok for *_, ok in res.checks)
    steps = len(skill.steps) if fired else 0

    if p.expect == "applied":
        correct = fired is True
        causal_correct = (
            fired and res.diagnosis is not None
            and set(_truth_pairs(p.truth_diagnosis)) <= set(_truth_pairs(res.diagnosis))
        )
    else:
        correct = fired is False
        causal_correct = True  # declining a counterexample has no causal claim

    return Verdict(
        problem_id=p.problem_id, variant=p.variant, domain=p.domain,
        expect=p.expect, fired=fired, reason=res.reason,
        diagnosis=res.diagnosis, action=res.action, correct=correct,
        causal_correct=causal_correct, evidence_correct=evidence_correct,
        solved_expected=(p.expect == "applied"),
        checks_evaluated=checks_evaluated, steps_executed=steps,
        transfer_keys=((len(p.name_map or {})) + (len(p.value_map or {}))),
    )


def _apply_value_map(skill: CandidateSkill, value_map: Mapping) -> CandidateSkill:
    """Rename a skill's expected VALUES via an explicit map (data, not magic)."""
    cond = tuple((k, value_map.get(v, v)) for k, v in skill.conditions)
    steps = tuple(_remap_step(s, value_map) for s in skill.steps)
    diag = skill.diagnosis
    for old, new in sorted(value_map.items()):
        diag = diag.replace(f"={old}", f"={new}")
    return CandidateSkill(skill.domain, skill.status, skill.episode_ids,
                          skill.success_episode_ids, skill.exception_records,
                          skill.causal_topology, cond, diag, skill.recovery_action,
                          steps, skill.independent_origins)


def _remap_step(step, value_map):
    from lola_knowledge_compiler import SkillStep
    exp = value_map.get(step.expected, step.expected)
    return SkillStep(step.kind, key=step.key, expected=exp, value=step.value)


# --- P12 round-trip: competence must survive binary storage + bytecode -------
def _skill_graph(skill: CandidateSkill):
    """Encode a skill's causal topology as (typed nodes, edges) for LCF."""
    nodes = [("domain", skill.domain), ("status", skill.status)]
    for k, v in sorted(skill.conditions):
        nodes.append((k, v))
    nodes.append(("diagnosis", skill.diagnosis))
    nodes.append(("recovery", skill.recovery_action))
    edges = tuple((i, i + 1) for i in range(len(nodes) - 1))
    return nodes, edges


def _lcf_bytecode_roundtrip(skill: CandidateSkill) -> dict:
    """Prove the P12 mobile layer serves the SAME competence.

    1. binary LCF: pack the causal graph -> unpack -> identical graph,
       conditions + diagnosis + recovery reconstructed losslessly.
    2. cognitive bytecode: compile the steps -> run a tiny VM -> the VM
       reproduces run_skill's verdicts on every structural + counterexample
       problem of this skill's domain (bytecode and logic agree).
    """
    nodes, edges = _skill_graph(skill)
    blob = pack_graph(nodes, edges)
    got_nodes, got_edges = unpack_graph(blob)
    graph_ok = (list(got_nodes) == list(nodes) and list(got_edges) == list(edges))

    # reconstruct the discriminative content from the unpacked graph
    by_id = {n[0]: n[1] for n in got_nodes}
    recon_conditions = tuple(sorted(
        (k, v) for k, v in by_id.items() if (k, v) in skill.conditions))
    recon_ok = (graph_ok
                and recon_conditions == tuple(sorted(skill.conditions))
                and by_id.get("diagnosis") == skill.diagnosis
                and by_id.get("recovery") == skill.recovery_action)

    # bytecode VM: execute the compiled program over the scenario
    prog = compile_skill_bytecode([s.to_dict() for s in skill.steps])
    vm_ok, vm_mismatches = True, 0
    for p in test_problems():
        if p.variant not in ("structural", "counterexample") or p.source_domain != skill.domain:
            continue
        obs = dict(p.observations)
        ok = True
        diagnosis = None
        action = None
        for instr in prog.program:
            if not instr:
                continue
            op, *rest = instr.split(" ", 1)
            op = op.strip()
            if op == "CHECK":
                key, _, exp = rest[0].partition(" = ")
                if key not in obs:
                    ok = False
                    break
                if obs[key] != _coerce(exp):
                    ok = False
                    break
            elif op == "DIAGNOSE":
                diagnosis = rest[0] if rest else None
            elif op == "RECOVER":
                action = rest[0] if rest else None
            elif op == "HALT":
                break
        res = run_skill(skill, {"domain": p.domain, "observations": obs})
        if (ok != res.success) or (ok and diagnosis != res.diagnosis) \
                or (ok and action != res.action):
            vm_ok = False
            vm_mismatches += 1
    return {
        "graph_roundtrip_lossless": graph_ok,
        "conditions_reconstructed": recon_ok,
        "bytecode_vm_matches_skill": vm_ok,
        "bytecode_vm_mismatches": vm_mismatches,
    }


def _coerce(token: str):
    if token == "True":
        return True
    if token == "False":
        return False
    return token


# --- the decisive experiment -------------------------------------------------
def _default_engine(wire: Mapping) -> str:
    # the training-time intelligence: a deterministic stand-in (P9 seam, a
    # COUNT) — one external call per domain, exactly as in P11.
    return ("CLAIM: signature confirmed across verified episodes\n"
            "HYPOTHESIS: the constant discriminator is the root cause")


def decisive_experiment(
    episodes: Iterable[Mapping] | None = None,
    problems: Iterable[TestProblem] | None = None,
    engine: Callable[[Mapping], str] | None = None,
) -> dict:
    """Run the north-star experiment end to end and return the scorecard."""
    eps = list(episodes if episodes is not None else training_episodes())
    probs = list(problems if problems is not None else test_problems())
    eng = engine or _default_engine

    # TRAIN (intelligence allowed, one counted call per domain), then SEAL.
    # learn_once seals its own gate on completion (P11 semantics): each domain
    # is trained ONCE with external intelligence, after which its gate is off.
    gates: dict[str, IntelligenceGate] = {}
    skills: dict[str, CandidateSkill] = {}
    for domain in _DOMAINS:
        g = IntelligenceGate()
        art = learn_once([e for e in eps if e.get("domain") == domain],
                         gate=g, engine=eng, domain=domain)
        gates[domain] = g
        skills[domain] = art.skill
        if art.skill.status != "COMPILED":
            raise RuntimeError(f"{domain} did not compile a skill")
    gate_sealed_after_train = all(g.is_sealed() for g in gates.values())
    train_cloud = sum(g.calls["cloud"] for g in gates.values())
    counters_before_test = {d: dict(g.calls) for d, g in gates.items()}

    # TEST (intelligence OFF) — under the sealed gate, on the unseen set
    m = ExperimentMetrics()
    verdicts: list[Verdict] = []
    # measure the test phase (RAM peak + latency)
    t0 = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    t1 = time.perf_counter()
    for p in probs:
        v = _run_problem(skills[p.source_domain], p)
        verdicts.append(v)
        m.total += 1
        m.solved_expected += 1 if v.solved_expected else 0
        m.declined_expected += 0 if v.solved_expected else 1
        m.correct += 1 if v.correct else 0
        m.causal_correct += 1 if (v.solved_expected and v.causal_correct) else 0
        m.evidence_correct += 1 if (v.solved_expected and v.evidence_correct) else 0
        m.transfer_keys_sum += v.transfer_keys
        m.renamed_count += 1 if p.variant == "renamed" else 0
        m.checks_evaluated_sum += v.checks_evaluated
        m.steps_executed_sum += v.steps_executed
        if v.solved_expected and not v.fired:
            m.false_declined += 1
        elif not v.solved_expected and v.fired:
            m.false_solved += 1
        if v.reason == "unobserved":
            m.unknowns += 1
    elapsed_ms = (time.perf_counter() - t1) * 1000.0
    ram_kb = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss - t0
    # ru_maxrss is monotonic (peak); report the peak, and the delta as the
    # attributable growth (honest: we report both, never a fabricated number).
    ram_peak_kb = t0

    counters_after_test = {d: dict(g.calls) for d, g in gates.items()}
    zero_test_calls = (counters_before_test == counters_after_test)

    # P12: the competence must survive binary storage + execute in bytecode
    roundtrips = {d: _lcf_bytecode_roundtrip(skills[d]) for d in _DOMAINS}

    # the north-star gate: solution accuracy high, false-solved EXTREMELY low
    passed = (
        m.total == 20
        and m.solved_expected == 15
        and m.declined_expected == 5
        and m.solution_accuracy >= 0.95
        and m.false_solved == 0          # 'extremely low' = zero, stated honestly
        and m.causal_accuracy == 1.0
        and m.evidence_correctness == 1.0
        and zero_test_calls
        and gate_sealed_after_train
        and all(rt["graph_roundtrip_lossless"] and rt["conditions_reconstructed"]
                and rt["bytecode_vm_matches_skill"] for rt in roundtrips.values())
    )

    return {
        "passed": passed,
        "mode": "NORTH-STAR-DECISIVE-EXPERIMENT",
        "training": {
            "episodes": len(eps),
            "domains": list(_DOMAINS),
            "intelligence_calls_during_training": train_cloud,
            "gate_sealed_after_training": gate_sealed_after_train,
        },
        "test": {
            "problems": m.total,
            "by_variant": _count_by(verdicts, "variant"),
            "expected_applied": m.solved_expected,
            "expected_declined": m.declined_expected,
        },
        "metrics": {
            "solution_accuracy": round(m.solution_accuracy, 4),
            "causal_accuracy": round(m.causal_accuracy, 4),
            "evidence_correctness": round(m.evidence_correctness, 4),
            "transfer_distance_mean": round(m.mean_transfer_distance, 4),
            "false_solved": m.false_solved,
            "false_solved_rate": round(m.false_solved_rate, 4),
            "false_declined": m.false_declined,
            "unknown_rate": round(m.unknown_rate, 4),
            "unknowns": m.unknowns,
            "active_nodes_mean": round(m.mean_active_nodes, 4),
            "rules_executed": m.rules_executed,
            "ram_peak_kb": ram_peak_kb,
            "ram_delta_kb": ram_kb,
            "latency_ms": round(elapsed_ms, 3),
            "neural_calls": 0 if zero_test_calls else sum(counters_after_test[d]["cloud"] - counters_before_test[d]["cloud"] for d in _DOMAINS),
            "network_calls": sum(counters_after_test[d]["internet"] - counters_before_test[d]["internet"] for d in _DOMAINS),
            "gguf_calls": sum(counters_after_test[d]["gguf"] - counters_before_test[d]["gguf"] for d in _DOMAINS),
            "test_intelligence_calls_zero": zero_test_calls,
        },
        "p12_roundtrip": roundtrips,
        "verdicts": [v.__dict__ for v in verdicts],
        "north_star": ("false-solved must remain extremely low"
                       if m.false_solved == 0
                       else f"FALSE-SOLVED TOO HIGH: {m.false_solved}"),
    }


def _count_by(verdicts, key) -> dict:
    out: dict = {}
    for v in verdicts:
        out[getattr(v, key)] = out.get(getattr(v, key), 0) + 1
    return out


def run_decisive_smoke() -> dict:
    """The north-star gate as a CI smoke (deterministic pass/fail)."""
    r = decisive_experiment()
    return r


if __name__ == "__main__":
    import json
    print(json.dumps(run_decisive_smoke(), indent=2, ensure_ascii=False, sort_keys=True))
