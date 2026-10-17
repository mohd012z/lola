"""Pytest wrapper + synthetic-tree RED proof for the ChatGPT-API gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM tests (IntelligenceRouterTest cloud* cases,
ProviderConfigRepositoryTest priority_* cases) in the Android APK job.
"""
from __future__ import annotations

from pathlib import Path

from lola_android_chatgpt_api import run_android_chatgpt_api_smoke


def test_real_tree_passes() -> None:
    root = Path(__file__).resolve().parent.parent
    r = run_android_chatgpt_api_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert r["passed"], f"gate failed on real tree: {failed}"


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_chatgpt_api_smoke(tmp_path)
    assert not r["passed"]
    # Every non-negative check must go RED on a missing tree. The two that
    # may stay green are documented: cloud_has_no_privacy_gate (its
    # segment is empty on a missing tree — the negative is vacuously true)
    # and auto_privacy_gate_intact (pins a PRE-EXISTING fact, not this
    # slice's change).
    failed = {c["check"] for c in r["checks"] if not c["ok"]}
    assert failed, "the empty tree must be RED"
    for ok in set(c["check"] for c in r["checks"] if c["ok"]):
        assert ok in {"cloud_has_no_privacy_gate", "auto_privacy_gate_intact"}, ok
