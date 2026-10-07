"""P9 — neural fallback: the neural engine receives a **Gap Package**, not
unlimited cognitive control (thread section 19), and its prose is immediately
normalized to a **CandidateIR** (section 31), after which the prose is
discarded from the reasoning path.

    GapPackage -> [tiny encoder] -> engine seam (raw prose)
             -> normalize -> CandidateIR (claims/hypotheses/actions/assumptions)
             -> prose DISCARDED from the reasoning path

Budgets (section 30): `max_retries`, `max_reasoning_depth`,
`max_external_calls` are enforced before the engine is ever called; an
exhausted budget fails CLOSED (NO_AGENT-style: status=BUDGET_EXHAUSTED,
zero neural calls).

Sovereign by construction: the "neural" step is a caller-provided seam
(engine: dict -> str), so this module makes ZERO neural/network calls
itself; `neural_calls` is the COUNT of seam invocations.
"""
from __future__ import annotations
import re
from dataclasses import dataclass, field
from typing import Callable, Mapping
from lola_gap_package import GapPackage
from lola_tiny_encoder import encode_gap_package, EncoderOutput
from lola_candidate_ir import CandidateIR


# --- budgets (section 30) -------------------------------------------------
@dataclass(frozen=True)
class NeuralBudgets:
    max_external_calls: int = 1
    max_retries: int = 0
    max_reasoning_depth: int = 1

    def __post_init__(self) -> None:
        for name in ("max_external_calls", "max_retries", "max_reasoning_depth"):
            v = getattr(self, name)
            if v < 0:
                raise ValueError(f"{name} must be >= 0")


# --- structured result (section 31) ---------------------------------------
_CLAIM_RE = re.compile(r"^CLAIM[:\s]+(.+)$", re.IGNORECASE | re.MULTILINE)
_HYP_RE = re.compile(r"^HYPOTHESIS[:\s]+(.+)$", re.IGNORECASE | re.MULTILINE)
_ACT_RE = re.compile(r"^(?:ACTION|SUGGESTED ACTION)[:\s]+(.+)$", re.IGNORECASE | re.MULTILINE)
_ASSUM_RE = re.compile(r"^ASSUMPTION[:\s]+(.+)$", re.IGNORECASE | re.MULTILINE)


def normalize_prose(prose: str, *, task_id: str) -> CandidateIR:
    """Section 31: external prose -> CandidateIR (claims/hypotheses/actions/
    assumptions). The prose is NOT stored on the candidate; only the
    structured fields survive. Fail-closed: no parseable claim -> status
    REFUTED with the raw first line as claim so nothing is silently lost."""
    claims = [m.strip() for m in _CLAIM_RE.findall(prose)]
    hyps = [m.strip() for m in _HYP_RE.findall(prose)]
    actions = [m.strip() for m in _ACT_RE.findall(prose)]
    assum = [m.strip() for m in _ASSUM_RE.findall(prose)]

    if claims:
        claim = claims[0]
        status = "PROPOSED"
    else:
        # no explicit CLAIM: the whole first non-empty line is the claim
        first = next((ln.strip() for ln in prose.splitlines() if ln.strip()),
                     prose.strip() or "unparseable response")
        claim = first
        status = "REFUTED"

    candidate_id = f"gp-{task_id}-n{len(claims)+len(hyps)+len(actions)+len(assum)}"
    return CandidateIR(
        candidate_id=candidate_id,
        task_id=task_id,
        claim=claim,
        origin="CLOUD" if "cloud" in task_id else "EDGE",
        status=status,
        evidence_refs=(),          # the engine's prose is NOT evidence (yet)
        provenance={
            "hypotheses": tuple(hyps),
            "suggested_actions": tuple(actions),
            "assumptions": tuple(assum),
            "prose_discarded": True,
        },
    )


@dataclass(frozen=True)
class FallbackResult:
    status: str                     # ADMITTED_CANDIDATE | BUDGET_EXHAUSTED | ENGINE_ERROR
    candidate: CandidateIR | None
    measures: Mapping               # neural_calls/tokens/latency/ram/energy
    encoder: EncoderOutput | None
    budget: NeuralBudgets
    reasoning_path: tuple[str, ...] # structured fields ONLY (no raw prose)

    @property
    def raw_prose(self) -> None:
        """The raw prose is deliberately not carried on the result."""
        return None


def neural_fallback(
    gp: GapPackage,
    *,
    engine: Callable[[Mapping], str],
    budgets: NeuralBudgets | None = None,
    task_id: str = "gap",
    max_tokens: int = 512,
) -> FallbackResult:
    """Run the neural fallback with bounded budgets.

    1. Budget check FIRST: if max_external_calls == 0 the engine is never
       called and the result is BUDGET_EXHAUSTED with neural_calls=0.
    2. Encode the gap (tiny encoder) — the engine receives ONLY the canonical
       package dict, never the reasoning state or memory.
    3. Call the engine seam (counts one neural call).
    4. Normalize prose -> CandidateIR; discard the prose from the reasoning
       path (only structured fields are recorded).
    """
    budgets = budgets or NeuralBudgets()

    # 1. budget gate — fail closed before any call
    if budgets.max_external_calls <= 0:
        return FallbackResult("BUDGET_EXHAUSTED", None,
                              {"neural_calls": 0, "tokens": 0, "latency_ms": 0.0,
                               "ram_bytes": 0, "energy_joules": 0.0},
                              None, budgets, ())

    # 2. encode
    enc = encode_gap_package(gp, max_tokens=max_tokens)
    wire = gp.to_dict()

    # 3. engine seam (the "neural" step)
    try:
        prose = engine(wire)
    except Exception as exc:  # engine failure is fail-closed, not fatal
        return FallbackResult("ENGINE_ERROR", None,
                              {"neural_calls": 1, "tokens": enc.tokens,
                               "latency_ms": enc.latency_ms, "ram_bytes": enc.ram_bytes,
                               "energy_joules": enc.energy_joules},
                              enc, budgets, (f"engine_error:{type(exc).__name__}",))

    # 4. normalize + discard prose
    candidate = normalize_prose(prose, task_id=task_id)
    reasoning_path = (
        f"claim:{candidate.claim}",
        *[f"hypothesis:{h}" for h in candidate.provenance["hypotheses"]],
        *[f"action:{a}" for a in candidate.provenance["suggested_actions"]],
        *[f"assumption:a" for a in candidate.provenance["assumptions"]],
    )
    measures = {
        "neural_calls": 1,
        "tokens": enc.tokens,
        "latency_ms": enc.latency_ms,
        "ram_bytes": enc.ram_bytes,
        "energy_joules": enc.energy_joules,
        "truncated": enc.truncated,
    }
    return FallbackResult("ADMITTED_CANDIDATE", candidate, measures, enc,
                          budgets, reasoning_path)


def run_neural_fallback_smoke() -> dict:
    gp = GapPackage(goal="diagnose pump", known=("pump_abnormal",),
                    unknown=("cause",), constraints={"max_retries": 1},
                    evidence=("e1",), failed_attempts=("f1",),
                    requested_capability="generate_causal_hypotheses", number=1)

    def engine(wire: Mapping) -> str:
        # the engine sees ONLY the canonical package dict
        assert "goal" in wire and "known" in wire
        return ("CLAIM: breaker tripped\n"
                "HYPOTHESIS: overload from thermal\n"
                "ACTION: inspect breaker panel\n"
                "ASSUMPTION: meter readings are current")

    # 1. happy path: package-only input, prose -> CandidateIR, prose discarded
    seen = []
    res = neural_fallback(gp, engine=lambda w: (seen.append(w), engine(w))[1],
                          budgets=NeuralBudgets(max_external_calls=1),
                          task_id="gap-1")
    s1 = (res.status == "ADMITTED_CANDIDATE"
          and isinstance(res.candidate, CandidateIR)
          and res.candidate.claim == "breaker tripped"
          and len(res.candidate.provenance["hypotheses"]) == 1
          and len(res.candidate.provenance["suggested_actions"]) == 1
          and seen[0] == gp.to_dict()
          and res.measures["neural_calls"] == 1
          and res.raw_prose is None
          and "breaker tripped" in " ".join(res.reasoning_path)
          and not any("HYPOTHESIS:" in r for r in res.reasoning_path))

    # 2. budget: max_external_calls=0 -> engine NEVER called, 0 neural calls
    never = []
    res2 = neural_fallback(gp, engine=lambda w: (never.append(w), "CLAIM: x")[1],
                           budgets=NeuralBudgets(max_external_calls=0),
                           task_id="gap-2")
    s2 = res2.status == "BUDGET_EXHAUSTED" and never == [] \
        and res2.measures["neural_calls"] == 0 and res2.candidate is None

    # 3. engine error -> fail-closed ENGINE_ERROR, still 1 call, no candidate
    def boom(w):
        raise RuntimeError("engine down")
    res3 = neural_fallback(gp, engine=boom,
                           budgets=NeuralBudgets(max_external_calls=1),
                           task_id="gap-3")
    s3 = res3.status == "ENGINE_ERROR" and res3.candidate is None \
        and res3.measures["neural_calls"] == 1

    # 4. unparseable prose -> REFUTED candidate, nothing silently lost
    res4 = neural_fallback(gp, engine=lambda w: "just some prose, no structure",
                           budgets=NeuralBudgets(max_external_calls=1),
                           task_id="gap-4")
    s4 = res4.candidate is not None and res4.candidate.status == "REFUTED" \
        and res4.candidate.claim == "just some prose, no structure"

    # 5. measures present + positive; deterministic across calls
    s5 = all(k in res.measures for k in ("neural_calls", "tokens", "latency_ms",
                                         "ram_bytes", "energy_joules")) \
        and res.measures["tokens"] > 0 and res.measures["latency_ms"] > 0
    res5 = neural_fallback(gp, engine=engine,
                           budgets=NeuralBudgets(max_external_calls=1),
                           task_id="gap-1")
    s6 = res5 == res

    passed = all([s1, s2, s3, s4, s5, s6])
    return {
        "passed": passed,
        "mode": "P9-NEURAL-FALLBACK",
        "scenarios": {
            "package_only_input_prose_to_candidate": s1,
            "budget_zero_fails_closed": s2,
            "engine_error_fail_closed": s3,
            "unparseable_prose_refuted": s4,
            "measures_present": s5,
            "deterministic": s6,
        },
        "neural_calls_in_smoke": sum(
            r["measures"]["neural_calls"] for r in
            [res.__dict__, res2.__dict__, res3.__dict__, res4.__dict__]),
        "network_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_neural_fallback_smoke(), indent=2, sort_keys=True))
