#!/usr/bin/env python3
"""Offline Codespaces configuration validation using the Python standard library."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

IMAGE = "mcr.microsoft.com/devcontainers/python:1-3.12-bookworm"
POST_CREATE = "python -m pip install --disable-pip-version-check -r requirements-test.txt"


def validate(config: Any, root: Path) -> list[str]:
    """Return actionable configuration violations without side effects."""
    errors: list[str] = []
    if not isinstance(config, dict):
        return ["devcontainer.json must contain a JSON object"]

    if config.get("image") != IMAGE:
        errors.append(f"image must be {IMAGE}")
    if config.get("remoteUser") != "vscode":
        errors.append("remoteUser must be vscode (not root)")
    if config.get("postCreateCommand") != POST_CREATE:
        errors.append("postCreateCommand must install the pinned test dependencies")
    if not (root / "requirements-test.txt").is_file():
        errors.append("requirements-test.txt is missing")
    if config.get("privileged", False) is not False:
        errors.append("privileged containers are not permitted")

    customizations = config.get("customizations", {})
    vscode = customizations.get("vscode", {}) if isinstance(customizations, dict) else {}
    extensions = vscode.get("extensions", []) if isinstance(vscode, dict) else []
    if not isinstance(extensions, list) or "ms-python.python" not in extensions:
        errors.append("VS Code must include ms-python.python")

    run_args = config.get("runArgs", [])
    if not isinstance(run_args, list) or any(
        not isinstance(arg, str) or arg.startswith(("--privileged", "--device", "--cap-add")) or "/var/run/docker.sock" in arg
        for arg in run_args
    ):
        errors.append("runArgs must not request privileged/device/capability access")
    return errors


def verify_repository(root: Path) -> list[str]:
    """Validate the checked-out source tree, including malformed JSON."""
    path = root / ".devcontainer" / "devcontainer.json"
    try:
        config = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        return [f"cannot read valid {path}: {exc}"]
    return validate(config, root)


def main() -> int:
    root = Path(__file__).resolve().parents[1]
    errors = verify_repository(root)
    for error in errors:
        print(f"FAIL: {error}")
    if errors:
        return 1
    print("PASS: LOLA Codespaces configuration contract")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
