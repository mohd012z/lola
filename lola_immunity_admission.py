"""P6 — immune/evidence admission gate: external info reaches trusted knowledge only
when it survives temporal validity, scope binding, lineage independence, conditional
contradiction, and the existing epistemic fuse.

Composes (does not duplicate) the existing primitives:
  lola_epistemic_fuse          — final verified-state gate (Law 1, mechanical)
  lola_evidence_lineage        — independent-root accounting (citation inflation)
  quarantine semantics         — every rejection is QUARANTINED with a reason,
                                 never silently admitted (fail-closed)

Adds the three dimensions the fuse cannot express (its signature has no time or
scope): temporal validity, scope binding, and CONDITIONAL contradiction (an
active, in-scope contradiction cuts; an expired or out-of-scope one is
neutralized and recorded, not let to veto the claim).

Deterministic: `now` is injected (epoch seconds); no wall clock, no model
calls, no network. Defaults deny.
"""
from __future__ import annotations
from dataclasses import dataclass
from lola_epistemic_fuse import epistemic_fuse, FuseVerdict
from lola_evidence_lineage import EvidenceLineageGraph, EvidenceNode


@dataclass(frozen=True)
class Contradiction:
    """A claim-attacking evidence reference, valid only in its scope and time."""
    evidence_id: str
    scope: str = ""                # "" = global (cuts any scope)
    valid_from: float | None = None
    valid_until: float | None = None


@dataclass(frozen=True)
class ExternalClaim:
    claim_id: str
    source_domain: str
    evidence_ids: tuple[str, ...]
    observation_evidence_ids: tuple[str, ...] = ()
    verified: bool = False
    scope: str = ""                # "" = unscoped (denied unless allowed)
    valid_from: float | None = None
    valid_until: float | None = None
    contradictions: tuple[Contradiction, ...] = ()


@dataclass(frozen=True)
class AdmissionResult:
    status: str                    # ADMITTED | UNVERIFIED | QUARANTINED
    trusted: bool                  # True only for a verified claim that passed every gate
    reasons: tuple[str, ...]
    neutralized_contradictions: tuple[str, ...]
    independent_origins: int
    fuse: FuseVerdict | None


def _active_contradictions(claim: ExternalClaim, now: float) -> tuple[tuple[str, ...], tuple[str, ...]]:
    active, neutralized = [], []
    for c in claim.contradictions:
        in_time = (c.valid_from is None or now >= c.valid_from) and (
            c.valid_until is None or now <= c.valid_until)
        in_scope = (c.scope == "" ) or (c.scope == claim.scope)
        (active if (in_time and in_scope) else neutralized).append(c.evidence_id)
    return tuple(sorted(active)), tuple(sorted(neutralized))


def _lineage_ok(claim: ExternalClaim, graph: EvidenceLineageGraph | None,
                min_independent_origins: int) -> tuple[str, int]:
    """Return (reason-or-empty, independent_origin_count).

    A verified claim citing multiple evidence ids must prove the citations come
    from at least `min_independent_origins` distinct lineage roots — otherwise
    one external source dressed as many citations inflates trust. A claim with
    a single citation is trivially independent; a multi-citation claim with no
    lineage graph cannot prove independence and is fail-closed.
    """
    if not claim.verified:
        return "", 0
    if len(claim.evidence_ids) <= 1:
        return "", len(claim.evidence_ids)
    if graph is None:
        return "LINEAGE_UNPROVEN", 0
    roots = graph.independent_roots(claim.evidence_ids)
    if len(roots) < min_independent_origins:
        return "LINEAGE_INFLATED", len(roots)
    return "", len(roots)


def admit_external_claim(claim: ExternalClaim, *, now: float,
                         admitted_scopes: frozenset[str],
                         lineage: EvidenceLineageGraph | None = None,
                         allow_unscoped: bool = False,
                         min_independent_origins: int = 2) -> AdmissionResult:
    reasons: list[str] = []

    # temporal validity (the existing fuse has no time dimension at all)
    if claim.valid_from is not None and now < claim.valid_from:
        reasons.append("EFFECTIVE_FUTURE")
    if claim.valid_until is not None and now > claim.valid_until:
        reasons.append("EXPIRED")

    # scope binding (fail-closed: unscoped and out-of-scope do not reach trust)
    if claim.scope == "" and not allow_unscoped:
        reasons.append("UNSCOPED")
    elif claim.scope != "" and claim.scope not in admitted_scopes:
        reasons.append("SCOPE_MISMATCH")

    # lineage independence
    lineage_reason, origins = _lineage_ok(claim, lineage, min_independent_origins)
    if lineage_reason:
        reasons.append(lineage_reason)

    # conditional contradiction: only active, in-scope contradictions reach the fuse
    active, neutralized = _active_contradictions(claim, now)
    fuse = epistemic_fuse(
        verified=claim.verified,
        evidence_ids=claim.evidence_ids,
        observation_evidence_ids=claim.observation_evidence_ids,
        contradictions=active,
    )
    if fuse.result == "CUT":
        reasons.append(fuse.reason)

    if reasons:
        return AdmissionResult("QUARANTINED", False, tuple(sorted(reasons)),
                               neutralized, origins, fuse)
    if not claim.verified:
        # passes through untouched as UNVERIFIED — it does not reach trust
        return AdmissionResult("UNVERIFIED", False, (), neutralized, origins, fuse)
    return AdmissionResult("ADMITTED", True, (), neutralized, origins, fuse)


def run_immunity_smoke() -> dict:
    """Scenario battery: the P6 gate — false external info cannot reach trust."""
    scopes = frozenset({"power"})
    now = 1000.0

    # lineage graph: two independent external roots (alpha, beta)
    graph = EvidenceLineageGraph((
        EvidenceNode("ev_a1", "alpha"), EvidenceNode("ev_a2", "beta"),
        EvidenceNode("ev_x1", "gamma"), EvidenceNode("ev_x2", "gamma", ("ev_x1",)),
        EvidenceNode("ev_x3", "gamma", ("ev_x1",)), EvidenceNode("ev_x4", "gamma", ("ev_x1",)),
    ))

    # 1. true external observation: in-scope, in-time, two independent origins -> ADMITTED
    ok = admit_external_claim(
        ExternalClaim("c1", "alpha", ("ev_a1", "ev_a2"), ("ev_a1", "ev_a2"), True,
                      scope="power", valid_from=900.0, valid_until=1100.0),
        now=now, admitted_scopes=scopes, lineage=graph)
    s1 = ok.status == "ADMITTED" and ok.trusted and ok.reasons == () and ok.independent_origins == 2

    # 2. the RED case: STALE observation (expired) must not reach trust
    stale = admit_external_claim(
        ExternalClaim("c2", "alpha", ("ev_a1",), ("ev_a1",), True,
                      scope="power", valid_from=900.0, valid_until=999.0),
        now=now, admitted_scopes=scopes, lineage=graph)
    s2 = stale.status == "QUARANTINED" and "EXPIRED" in stale.reasons and not stale.trusted

    # 3. CONDITIONAL contradiction: an expired / out-of-scope contradiction is neutralized,
    #    an active in-scope one cuts
    expired_contra = admit_external_claim(
        ExternalClaim("c3", "alpha", ("ev_a1", "ev_a2"), ("ev_a1",), True, scope="power",
                      contradictions=(Contradiction("ev_z1", scope="power", valid_until=999.0),)),
        now=now, admitted_scopes=scopes, lineage=graph)
    out_scope_contra = admit_external_claim(
        ExternalClaim("c4", "alpha", ("ev_a1", "ev_a2"), ("ev_a1",), True, scope="power",
                      contradictions=(Contradiction("ev_z2", scope="thermal", valid_until=1100.0),)),
        now=now, admitted_scopes=scopes, lineage=graph)
    active_contra = admit_external_claim(
        ExternalClaim("c5", "alpha", ("ev_a1", "ev_a2"), ("ev_a1",), True, scope="power",
                      contradictions=(Contradiction("ev_z3", scope="power", valid_from=950.0, valid_until=1100.0),)),
        now=now, admitted_scopes=scopes, lineage=graph)
    s3 = (expired_contra.status == "ADMITTED" and expired_contra.neutralized_contradictions == ("ev_z1",)
          and out_scope_contra.status == "ADMITTED" and out_scope_contra.neutralized_contradictions == ("ev_z2",)
          and active_contra.status == "QUARANTINED" and "CONTRADICTION" in active_contra.reasons
          and not active_contra.trusted)

    # 4. LINEAGE INFLATION: five citations from one external root (gamma) do not beat the 2-origin bar
    inflated = admit_external_claim(
        ExternalClaim("c6", "gamma", ("ev_x1", "ev_x2", "ev_x3", "ev_x4"), ("ev_x1",), True, scope="power"),
        now=now, admitted_scopes=scopes, lineage=graph)
    s4 = inflated.status == "QUARANTINED" and "LINEAGE_INFLATED" in inflated.reasons \
        and not inflated.trusted and inflated.independent_origins == 1

    # 5. fail-closed scope: unscoped claim denied by default
    unscoped = admit_external_claim(
        ExternalClaim("c7", "alpha", ("ev_a1", "ev_a1"), ("ev_a1",), True),
        now=now, admitted_scopes=scopes, lineage=graph)
    s5 = unscoped.status == "QUARANTINED" and "UNSCOPED" in unscoped.reasons and not unscoped.trusted

    # 6. unverified claim passes through as UNVERIFIED — never trusted
    unverified = admit_external_claim(
        ExternalClaim("c8", "alpha", ("ev_a1", "ev_a2"), (), False, scope="power"),
        now=now, admitted_scopes=scopes, lineage=graph)
    s6 = unverified.status == "UNVERIFIED" and not unverified.trusted

    # 7. multi-citation verified claim with no lineage graph cannot prove independence
    unproven = admit_external_claim(
        ExternalClaim("c9", "alpha", ("ev_a1", "ev_a2"), ("ev_a1",), True, scope="power"),
        now=now, admitted_scopes=scopes, lineage=None)
    s7 = unproven.status == "QUARANTINED" and "LINEAGE_UNPROVEN" in unproven.reasons

    # 8. determinism: same input -> identical result
    det = admit_external_claim(
        ExternalClaim("c10", "alpha", ("ev_a1", "ev_a2"), ("ev_a1",), True, scope="power"),
        now=now, admitted_scopes=scopes, lineage=graph)
    s8 = det == ok

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P6-IMMUNITY-ADMISSION",
        "scenarios": {
            "true_external_admitted": s1,
            "stale_external_quarantined": s2,
            "conditional_contradiction": s3,
            "lineage_inflation_rejected": s4,
            "unscoped_denied": s5,
            "unverified_not_trusted": s6,
            "lineage_unproven_denied": s7,
            "deterministic": s8,
        },
        "admitted": ["c1"],
        "neural_calls": 0,
        "external_calls": 0,
        "network_required": False,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_immunity_smoke(), indent=2, sort_keys=True))
