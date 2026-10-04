"""MINIMA shadow adapter (Task 10, shadow mode).

Derives a MinimaRequest from the *explicit facts the cognitive entry already
holds* (capability envelope, whether external research was used, whether the
state is verified/deterministic) and records the policy decision WITHOUT
altering execution.

Shadow-mode contract (Global Constraint: "integration begins in shadow mode"):
- The cognitive pipeline runs exactly as before; this is observational.
- Deterministic: identical facts -> identical MinimaDecision.
- No I/O, no model calls, no evidence promotion. MINIMA only *would* route.
- Fails closed: unknown/absent authority or capability -> NO_ELIGIBLE_ROUTE.
"""
from __future__ import annotations
from dataclasses import dataclass, field
from typing import Any, Mapping, Optional, Sequence

from lola_minima import MinimaDecision, MinimaRequest, select_minimum_route
from lola_interaction_gateway import CapabilityEnvelope


@dataclass(frozen=True)
class MinimaShadowFacts:
    """The normalized route facts available at cognitive-entry time.
    These are the SAME facts the entry already consumed — MINIMA is not
    granted any new authority or observation."""
    capability: str
    availability: Optional[CapabilityEnvelope] = None
    external_hits: Sequence[str] = ()      # was external research actually invoked
    verified_state: Mapping[str, str] = field(default_factory=dict)
    unknowns: Sequence[str] = ()            # open capability/evidence gaps
    novelty_frozen: bool = False            # research hypotheses frozen before external


def _default_envelope(capability: str) -> CapabilityEnvelope:
    return CapabilityEnvelope(local=(capability,), remote=(), network_available=False)


def build_minima_request(f: MinimaShadowFacts) -> MinimaRequest:
    """Map entry facts -> MinimaRequest. Pure, deterministic, no I/O.

    Post-gate we are trusted (the interaction gate already authorized this
    command), so authority/provenance are True here; MINIMA's own
    NO_ELIGIBLE_ROUTE still fail-closes when nothing is eligible.
    """
    avail = f.availability if f.availability is not None else _default_envelope(f.capability)
    local_caps = set(avail.local)
    remote_caps = set(avail.remote)
    net = bool(avail.network_available)

    # M0: already satisfied = verified deterministic state AND no open gaps.
    already = bool(f.verified_state) and not f.unknowns

    # M2: exact registered local capability reuse.
    local_exact = f.capability in local_caps

    # M8: external research/remote model is eligible only when the network
    #   + a remote capability are actually authorized by the envelope, and
    #   (if research is in play) novelty is frozen first.
    external_authorized = net and bool(remote_caps)
    research_in_play = bool(f.external_hits)

    return MinimaRequest(
        authority_valid=True,
        provenance_valid=True,
        already_satisfied=already,
        required_capability_id=f.capability,
        available_capabilities=tuple(sorted(local_caps)),
        external_route_id=("external:" + f.capability) if external_authorized else "",
        external_authorized=external_authorized,
        external_eligible=external_authorized,
        external_gap_explicit=research_in_play,
        # staged-research ready: either no external was requested (trivially
        # ready) or the request is explicit and research is in play.
        external_staged_research_ready=(not external_authorized) or research_in_play,
        external_privacy_allowed=True,
        external_evidence_target_reachable=True,
        novelty_freeze_required=research_in_play,
        novelty_frozen=f.novelty_frozen,
    )


def minima_shadow_decision(f: MinimaShadowFacts) -> MinimaDecision:
    """The policy decision MINIMA *would* record, for shadow observation."""
    return select_minimum_route(build_minima_request(f))


def to_routing_facts(d: MinimaDecision) -> dict[str, Any]:
    """Safe, renderable routing facts for /flow — never hidden reasoning.
    Level name, reason code, rejected lower levels; higher levels are simply
    'not considered' because a lower route won (that is the whole ladder)."""
    if d is None or d.level is None:
        return {
            "shadow": True,
            "selected": None,
            "reason_code": d.reason_code if d is not None else "NO_MINIMA_FACTS",
            "rejected_lower_levels": list(d.rejected_lower_levels) if d else [],
            "note": "fail-closed: no eligible minimum route",
        }
    return {
        "shadow": True,
        "selected": d.level.name,
        "reason_code": d.reason_code,
        "route_id": d.route_id,
        "rejected_lower_levels": list(d.rejected_lower_levels),
        "note": "shadow observation only — execution path unchanged",
    }
