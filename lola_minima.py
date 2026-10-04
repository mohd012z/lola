"""MINIMA v1 deterministic minimum-intervention routing policy.

Consumes normalized facts only. It performs no I/O, cache inspection, provider
execution, or model calls. Reuse eligibility therefore must already be bound
and verified by the authoritative upstream components.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import IntEnum
from typing import Optional, Tuple


class MinimaLevel(IntEnum):
    M0 = 0
    M1 = 1
    M2 = 2
    M3 = 3
    M4 = 4
    M5 = 5
    M6 = 6
    M7 = 7
    M8 = 8


@dataclass(frozen=True)
class MinimaRequest:
    authority_valid: bool
    provenance_valid: bool
    already_satisfied: bool = False
    deterministic_direct: bool = False
    direct_route_id: str = ""
    reusable_result_id: str = ""
    reuse_provenance_bound: bool = False
    reuse_equivalence_verified: bool = False
    reuse_evidence_verified: bool = False
    reuse_environment_bound: bool = False
    reuse_validity_known: bool = False
    reuse_stale: bool = False
    reuse_contradicted: bool = False

    def __post_init__(self) -> None:
        bool_fields = (
            "authority_valid", "provenance_valid", "already_satisfied",
            "deterministic_direct", "reuse_provenance_bound",
            "reuse_equivalence_verified", "reuse_evidence_verified",
            "reuse_environment_bound", "reuse_validity_known", "reuse_stale",
            "reuse_contradicted",
        )
        for name in bool_fields:
            if not isinstance(getattr(self, name), bool):
                raise TypeError(f"{name} must be bool")
        for name in ("direct_route_id", "reusable_result_id"):
            if not isinstance(getattr(self, name), str):
                raise TypeError(f"{name} must be str")


@dataclass(frozen=True)
class MinimaDecision:
    level: Optional[MinimaLevel]
    route_id: str
    reason_code: str
    rejected_lower_levels: Tuple[str, ...] = ()


def _verified_reuse(request: MinimaRequest) -> bool:
    return bool(
        request.reusable_result_id.strip()
        and request.reuse_provenance_bound
        and request.reuse_equivalence_verified
        and request.reuse_evidence_verified
        and request.reuse_environment_bound
        and request.reuse_validity_known
        and not request.reuse_stale
        and not request.reuse_contradicted
    )


def select_minimum_route(request: MinimaRequest) -> MinimaDecision:
    """Select the cheapest explicitly eligible route, failing closed."""
    if not isinstance(request, MinimaRequest):
        raise TypeError("request must be MinimaRequest")

    if not request.authority_valid:
        return MinimaDecision(None, "", "AUTHORITY_INVALID")
    if not request.provenance_valid:
        return MinimaDecision(None, "", "PROVENANCE_INVALID")

    if request.already_satisfied:
        return MinimaDecision(MinimaLevel.M0, "already-satisfied", "ALREADY_SATISFIED")

    if request.deterministic_direct:
        route_id = request.direct_route_id.strip()
        if not route_id:
            return MinimaDecision(None, "", "INVALID_DIRECT_ROUTE")
        return MinimaDecision(MinimaLevel.M0, route_id, "DETERMINISTIC_DIRECT")

    rejected = ["M0"]
    if _verified_reuse(request):
        return MinimaDecision(
            MinimaLevel.M1,
            request.reusable_result_id.strip(),
            "VERIFIED_REUSE",
            tuple(rejected),
        )

    rejected.append("M1")
    return MinimaDecision(None, "", "NO_ELIGIBLE_ROUTE", tuple(rejected))
