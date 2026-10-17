"""Pytest wrapper + synthetic-tree RED proof for the Aigentic-UI gate.

Source-level (stdlib, 0 model calls); the theme/insets/selector are exercised
at runtime by the JVM build + the real APK (the gate pins the SOURCE so the
identity and the three screenshot fixes can't regress).
"""

from __future__ import annotations

from pathlib import Path

from lola_android_aigentic_ui import run_android_aigentic_ui_smoke

REAL = Path(__file__).resolve().parent.parent


def test_real_tree_passes():
    r = run_android_aigentic_ui_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"


def test_synthetic_empty_tree_fails():
    # A bare tree (no theme file, no MainActivity wiring, no selector) must
    # go RED — the positive-presence checks (theme file, app-wide application,
    # edge-to-edge + insets, agent selector) all fail without the code.
    import tempfile
    with tempfile.TemporaryDirectory() as d:
        r = run_android_aigentic_ui_smoke(Path(d))
        failed = [c["check"] for c in r["checks"] if not c["ok"]]
        assert "aigentic_theme_file" in failed
        assert "theme_applied_in_mainactivity" in failed
        assert "agent_selector_above_composer" in failed
        assert len(failed) >= 4
