"""MINIMA v1 deterministic minimum-intervention routing policy.

M0 is deliberately small: it consumes normalized facts and returns a routing
decision.  This module performs no I/O, cache inspection, provider execution,
or model calls.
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

    def __post_init__(self) -> None:
        if not isinstance(self.authority_valid, bool):
            raise TypeError("authority_valid must be bool")
        if not isinstance(self.provenance_valid, bool):
            raise TypeError("provenance_valid must be bool")
        if not isinstance(self.already_satisfied, bool):
            raise TypeError("already_satisfied must be bool")
        if not isinstance(self.deterministic_direct, bool):
            raise TypeError("deterministic_direct must be bool")
        if not isinstance(self.direct_route_id, str):
            raise TypeError("direct_route_id must be str")


@dataclass(frozen=True)
class MinimaDecision:
    level: Optional[MinimaLevel]
    route_id: str
    reason_code: str
    rejected_lower_levels: Tuple[str, ...] = ()


def select_minimum_route(request: MinimaRequest) -> MinimaDecision:
    """Select the cheapest explicitly eligible route, failing closed.

    M0 is the only implemented tier in this branch. Later branches extend this
    function cumulatively while preserving M0 ordering.
    """
    if not isinstance(request, MinimaRequest):
        raise TypeError("request must be MinimaRequest")

    if not request.authority_valid:
        return MinimaDecision(None, "", "AUTHORITY_INVALID")
    if not request.provenance_valid:
        return MinimaDecision(None, "", "PROVENANCE_INVALID")

    if request.already_satisfied:
        return MinimaDecision(
            MinimaLevel.M0, "already-satisfied", "ALREADY_SATISFIED"
        )

    if request.deterministic_direct:
        route_id = request.direct_route_id.strip()
        if not route_id:
            return MinimaDecision(None, "", "INVALID_DIRECT_ROUTE")
        return MinimaDecision(
            MinimaLevel.M0, route_id, "DETERMINISTIC_DIRECT"
        )

    return MinimaDecision(None, "", "NO_ELIGIBLE_ROUTE", ("M0",))
