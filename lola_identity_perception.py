"""LOLA hybrid identity-perception capability contract.

The Android runtime owns sensor capture and biometric encoding. This module exposes
one canonical LOLA capability registration path and deliberately defaults to
CONTRACT_ONLY so the broker cannot claim runtime verification without an attached,
verified provider.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Any, Callable

from lola_v3_capability import Capability, CapabilityRegistry, CapabilityStatus, RiskClass


CAPABILITY_ID = "perception.identity.evaluate"


class BackendMode(str, Enum):
    HYBRID_AUTO = "HYBRID_AUTO"
    INTERNAL_ONLY = "INTERNAL_ONLY"
    MODEL_ONLY = "MODEL_ONLY"


class Assurance(str, Enum):
    BASIC = "BASIC"
    CALIBRATED = "CALIBRATED"
    SECURE = "SECURE"


@dataclass(frozen=True)
class IdentityPerceptionStatus:
    backend_mode: BackendMode
    face_backend: str
    voice_backend: str
    pad_available: bool
    calibrated: bool
    assurance: Assurance


def register_identity_perception(
    registry: CapabilityRegistry,
    handler: Callable[[Any], Any],
    *,
    status: CapabilityStatus = CapabilityStatus.CONTRACT_ONLY,
    provider: str = "lola-android-identity",
) -> Capability:
    """Register identity perception in the canonical LOLA capability registry.

    Default is CONTRACT_ONLY by design. A platform adapter may promote it to
    VERIFIED only after real runtime/model/sensor evidence exists.
    """
    capability = Capability(
        capability_id=CAPABILITY_ID,
        handler=handler,
        status=status,
        permissions=frozenset({"camera", "microphone"}),
        provider=provider,
        description="Hybrid local-first face/voice identity perception with fail-closed security gates",
        risk_class=RiskClass.HIGH,
        resource_cost="MEDIUM",
        timeout_seconds=10.0,
        cancellation_support=True,
    )
    registry.register(capability)
    return capability
