"""Independent deterministic validation for AURA provider output."""
from __future__ import annotations

from dataclasses import dataclass, replace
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


class ImageArtifactValidator(ArtifactValidator):
    """Basic structural image validation independent of filename/engine."""

    validator_id = "aura.image.signature.v1"

    def validate(self, result: ProviderResult) -> ArtifactEvidence:
        base = super().validate(result)
        if not base.valid:
            return replace(base, validator_id=self.validator_id)
        detected = self._detect(bytes(result.payload))
        if detected is None or detected != str(result.media_type):
            return replace(
                base,
                valid=False,
                evidence_id="",
                validator_id=self.validator_id,
                reason="image_signature_mismatch",
            )
        return replace(base, validator_id=self.validator_id)

    @staticmethod
    def _detect(payload: bytes) -> str | None:
        if payload.startswith(b"\x89PNG\r\n\x1a\n"):
            return "image/png"
        if len(payload) >= 3 and payload[:3] == b"\xff\xd8\xff":
            return "image/jpeg"
        if len(payload) >= 12 and payload[:4] == b"RIFF" and payload[8:12] == b"WEBP":
            return "image/webp"
        return None
