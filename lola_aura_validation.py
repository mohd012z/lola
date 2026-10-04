"""Independent deterministic validation for AURA provider output."""
from __future__ import annotations

from dataclasses import dataclass
from hashlib import sha256

from lola_aura_provider import ProviderResult


@dataclass(frozen=True)
class ArtifactEvidence:
    valid: bool
    evidence_id: str
    content_hash: str
    byte_length: int
    media_type: str
    provider_id: str
    capability: str
    validator_id: str = "aura.det.v1"
    reason: str = ""


class ArtifactValidator:
    def __init__(self, max_payload_bytes: int = 8 * 1024 * 1024) -> None:
        if max_payload_bytes <= 0:
            raise ValueError("max_payload_bytes must be positive")
        self.max_payload_bytes = int(max_payload_bytes)

    def validate(self, result: ProviderResult) -> ArtifactEvidence:
        payload = bytes(result.payload)
        digest = sha256(payload).hexdigest() if payload else ""
        reason = ""
        if not payload:
            reason = "empty_payload"
        elif len(payload) > self.max_payload_bytes:
            reason = "payload_too_large"
        elif not str(result.media_type).strip():
            reason = "missing_media_type"
        valid = not reason
        return ArtifactEvidence(
            valid=valid,
            evidence_id=f"artifact:sha256:{digest}" if valid else "",
            content_hash=digest,
            byte_length=len(payload),
            media_type=str(result.media_type),
            provider_id=str(result.provider_id),
            capability=str(result.capability),
            reason=reason,
        )
