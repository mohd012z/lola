"""One-time challenge contract for AURA physical-device qualification runs."""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
import secrets
import time


@dataclass(frozen=True)
class DeviceQualificationChallenge:
    nonce: str
    build_revision: str
    issued_at_unix: int
    expires_at_unix: int

    def canonical_json(self) -> str:
        return json.dumps(asdict(self), sort_keys=True, separators=(",", ":"))

    def sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()


def issue_device_challenge(build_revision: str, *, ttl_seconds: int = 900, now: int | None = None) -> DeviceQualificationChallenge:
    revision = build_revision.strip()
    if not revision:
        raise ValueError("build_revision_missing")
    if ttl_seconds < 60 or ttl_seconds > 3600:
        raise ValueError("challenge_ttl_out_of_range")
    issued = int(time.time()) if now is None else int(now)
    return DeviceQualificationChallenge(
        nonce=secrets.token_hex(16),
        build_revision=revision,
        issued_at_unix=issued,
        expires_at_unix=issued + ttl_seconds,
    )


def verify_device_challenge(
    challenge: DeviceQualificationChallenge,
    *, expected_build_revision: str,
    now: int | None = None,
) -> tuple[bool, tuple[str, ...]]:
    reasons: list[str] = []
    current = int(time.time()) if now is None else int(now)
    if challenge.build_revision != expected_build_revision:
        reasons.append("challenge_build_revision_mismatch")
    if len(challenge.nonce) < 32:
        reasons.append("challenge_nonce_invalid")
    if challenge.expires_at_unix <= challenge.issued_at_unix:
        reasons.append("challenge_window_invalid")
    if current < challenge.issued_at_unix:
        reasons.append("challenge_not_yet_valid")
    if current > challenge.expires_at_unix:
        reasons.append("challenge_expired")
    return not reasons, tuple(reasons)
