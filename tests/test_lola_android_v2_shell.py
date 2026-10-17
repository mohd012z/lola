"""Pytest wrapper + synthetic-tree RED proof for the v2-shell / Works gate.

Source-level (stdlib, 0 model calls); the corpus logic is exercised at runtime
by the JVM DocumentWorksTest (recursion, skip, budget) and the real APK.
"""

from __future__ import annotations

import tempfile
from pathlib import Path

from lola_android_v2_shell import run_android_v2_shell_smoke

REAL = Path(__file__).resolve().parent.parent


def test_real_tree_passes():
    r = run_android_v2_shell_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"


def test_synthetic_empty_tree_fails():
    # A bare tree (no shell, no works, no chat corpus wiring) must go RED —
    # the positive-presence checks all fail without the code.
    with tempfile.TemporaryDirectory() as d:
        r = run_android_v2_shell_smoke(Path(d))
        failed = [c["check"] for c in r["checks"] if not c["ok"]]
        assert "v2_shell_exists" in failed
        assert "v2_nav_tabs" in failed
        assert "works_folder_walk" in failed
        assert "works_jvm_tests" in failed
        assert len(failed) >= 5
