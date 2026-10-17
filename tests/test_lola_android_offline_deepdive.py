"""Pytest wrapper + synthetic-tree RED proof for the offline deep-dive gate.

Source-level (stdlib, 0 model calls); the runtime behaviour (real GGUF load +
inference) is exercised by the connected checks and the real APK — the baked
host llama.cpp bake-off (2026-10-17) is the quality evidence.
"""

from __future__ import annotations

import tempfile
from pathlib import Path

from lola_android_offline_deepdive import run_android_offline_deepdive_smoke

REAL = Path(__file__).resolve().parent.parent


def test_real_tree_passes():
    r = run_android_offline_deepdive_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"


def test_synthetic_empty_tree_fails():
    # A bare tree (no cmake fix, no sampler, no catalog, no template) must go
    # RED — all seven positive-presence checks fail without the code.
    with tempfile.TemporaryDirectory() as d:
        r = run_android_offline_deepdive_smoke(Path(d))
        failed = [c["check"] for c in r["checks"] if not c["ok"]]
        assert "cmake_accepts_android_third_party" in failed
        assert "runtime_packaged_flag" in failed
        assert "catalog_dropped_401_repos" in failed
        assert "sampler_repeat_penalty" in failed
        assert "token_budgets_raised" in failed
        assert "chat_template_applied" in failed
        assert len(failed) >= 6
