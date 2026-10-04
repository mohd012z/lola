"""Provider-neutral execution contracts for AURA-SEED."""
from __future__ import annotations

from dataclasses import dataclass, field
from hashlib import sha256
import json
from typing import Mapping, Protocol, Tuple


@dataclass(frozen=True)
class ProviderRequest:
    job_id: str
    capability: str
    goal: str
    must: Tuple[str, ...] = field(default_factory=tuple)
    must_not: Tuple[str, ...] = field(default_factory=tuple)
    references: Tuple[str, ...] = field(default_factory=tuple)
    capsule_fingerprint: str = ""


@dataclass(frozen=True)
class ProviderResult:
    provider_id: str
    capability: str
    media_type: str
    payload: bytes
    metadata: Mapping[str, object] = field(default_factory=dict)
    diagnostics: Mapping[str, object] = field(default_factory=dict)


class ProviderAdapter(Protocol):
    provider_id: str
    capabilities: Tuple[str, ...]

    def execute(self, request: ProviderRequest) -> ProviderResult: ...


class DeterministicMockProvider:
    """Dependency-free provider used to prove orchestration, never quality."""

    def __init__(self, provider_id: str, capabilities: Tuple[str, ...]) -> None:
        self.provider_id = str(provider_id)
        self.capabilities = tuple(capabilities)

    def execute(self, request: ProviderRequest) -> ProviderResult:
        if request.capability not in self.capabilities:
            raise ValueError(f"unsupported capability: {request.capability}")
        canonical = json.dumps({
            "capability": request.capability,
            "goal": request.goal,
            "must": list(request.must),
            "must_not": list(request.must_not),
            "references": list(request.references),
            "capsule_fingerprint": request.capsule_fingerprint,
        }, sort_keys=True, separators=(",", ":")).encode("utf-8")
        digest = sha256(canonical).hexdigest()
        payload = ("LOLA-AURA-MOCK:" + digest).encode("ascii")
        return ProviderResult(
            provider_id=self.provider_id,
            capability=request.capability,
            media_type="application/x-lola-aura-mock",
            payload=payload,
            metadata={"deterministic": True, "sha256_source": digest},
            diagnostics={"mock": True},
        )
