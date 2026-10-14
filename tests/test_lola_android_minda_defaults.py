"""Minda default cloud-provider gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on the
real tree, fails on synthetic roots missing the Minda constants or still
prefilling the old OpenAI default, and makes 0 model calls.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_minda_defaults import run_android_minda_defaults_smoke

REAL = Path(__file__).resolve().parent.parent

MINDA_DEFAULTS_KT = textwrap.dedent("""\
    package com.msa.lola.cloud
    object MindaProviderDefaults {
        const val ID: String = "minda"
        const val BASE_URL: String = "https://minda.cyberaman.my/v1"
        const val MODEL: String = "llm_model_fp8"
    }
""")

SETTINGS_KT = textwrap.dedent("""\
    package com.msa.lola.settings
    import com.msa.lola.cloud.MindaProviderDefaults
    fun screen() {
        var id by remember { mutableStateOf(MindaProviderDefaults.ID) }
        var baseUrl by remember { mutableStateOf(MindaProviderDefaults.BASE_URL) }
        var model by remember { mutableStateOf(MindaProviderDefaults.MODEL) }
        if (id.isBlank() || model.isBlank()) return
        configRepo.save(cfg)
        secrets.put(id, token)
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src/main/java/com/msa/lola"
    _write(tmp, f"{base}/cloud/MindaProviderDefaults.kt", MINDA_DEFAULTS_KT)
    _write(tmp, f"{base}/settings/LolaProviderSettingsScreen.kt", SETTINGS_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_minda_defaults_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_minda_defaults_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_defaults_object_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/cloud/MindaProviderDefaults.kt").unlink()
    r = run_android_minda_defaults_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["minda_defaults_object"] is False


def test_old_openai_default_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    settings = root / "android/app/src/main/java/com/msa/lola/settings/LolaProviderSettingsScreen.kt"
    settings.write_text(
        SETTINGS_KT
        .replace("MindaProviderDefaults.BASE_URL", '"https://api.openai.com/v1"')
        .replace("MindaProviderDefaults.MODEL", '"gpt-4o-mini"'),
        encoding="utf-8",
    )
    r = run_android_minda_defaults_smoke(root)
    assert r["passed"] is False
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["settings_openai_default_removed"] is False
    assert by["settings_prefill_baseurl"] is False
    assert by["settings_prefill_model"] is False
