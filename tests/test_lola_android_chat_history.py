"""Pytest wrapper + synthetic-tree RED proof for the chat-history + UI-recheck gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM tests (ChatHistoryTest, LolaChatBridgeHistoryTest) in the
Android APK job. Here we prove the gate itself: GREEN on the real tree, RED on
an empty tree (every check fails — this slice adds all of its files).
"""
from __future__ import annotations

from pathlib import Path

from lola_android_chat_history import run_android_chat_history_smoke


def test_real_tree_passes() -> None:
    r = run_android_chat_history_smoke()
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {[c['check'] for c in failed]}"
    assert r["model_calls"] == 0


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_chat_history_smoke(tmp_path)
    assert not r["passed"]
    assert all(not c["ok"] for c in r["checks"])
