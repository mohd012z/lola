"""Default-deny policy gate for LOLA AI engineering actions.

The gate checks structured, trusted authorization metadata. LLM-generated text,
retrieved web pages and APK contents must never create grants or expand scope.
"""
from __future__ import annotations
from dataclasses import dataclass
from pathlib import Path

READ_ACTIONS = frozenset({"apk.inventory", "dex.index", "smali.index", "code.search", "report.generate"})
WRITE_ACTIONS = frozenset({"workspace.patch", "workspace.build"})
NETWORK_ACTIONS = frozenset({"knowledge.fetch", "cloud.infer"})
ALL_ACTIONS = READ_ACTIONS | WRITE_ACTIONS | NETWORK_ACTIONS

@dataclass(frozen=True)
class Grant:
    root: Path
    actions: frozenset[str]
    authorized: bool
    allow_network: bool = False
    allow_cloud_upload: bool = False

def decide(action: str, target: Path, grant: Grant, *, user_confirmed: bool = False) -> dict:
    if action not in ALL_ACTIONS:
        return {"allowed": False, "reason": "unknown-action"}
    if not grant.authorized or action not in grant.actions:
        return {"allowed": False, "reason": "missing-authorization"}
    try:
        root = grant.root.resolve(strict=True)
        resolved = target.resolve(strict=False)
        if not resolved.is_relative_to(root):
            return {"allowed": False, "reason": "out-of-scope-path"}
    except (OSError, RuntimeError, ValueError):
        return {"allowed": False, "reason": "invalid-path"}
    if action in NETWORK_ACTIONS and not grant.allow_network:
        return {"allowed": False, "reason": "network-disabled"}
    if action == "cloud.infer" and not grant.allow_cloud_upload:
        return {"allowed": False, "reason": "cloud-upload-disabled"}
    if action in WRITE_ACTIONS and not user_confirmed:
        return {"allowed": False, "reason": "confirmation-required"}
    return {"allowed": True, "reason": "authorized"}
