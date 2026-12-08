"""Neutral provider form and retained filter regression; no live calls."""
from pathlib import Path
from lola_android_minda_defaults import run_android_minda_defaults_smoke

ROOT = Path(__file__).resolve().parent.parent

def test_real_tree_passes():
    result = run_android_minda_defaults_smoke(ROOT)
    assert result["passed"], result
    assert result["model_calls"] == 0

def test_missing_provider_policy_fails(tmp_path):
    import shutil
    rel = Path("android/app/src/main/java/com/msa/lola")
    for name in ("settings/LolaProviderSettingsScreen.kt", "cloud/ProviderEntryPolicy.kt", "cloud/ProviderFactory.kt"):
        dest = tmp_path / rel / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(ROOT / rel / name, dest)
    assert run_android_minda_defaults_smoke(tmp_path)["passed"]
    (tmp_path / rel / "cloud/ProviderEntryPolicy.kt").unlink()
    assert not run_android_minda_defaults_smoke(tmp_path)["passed"]

def test_legacy_defaults_and_paid_prefill_fail(tmp_path):
    import shutil
    rel = Path("android/app/src/main/java/com/msa/lola")
    for name in ("settings/LolaProviderSettingsScreen.kt", "cloud/ProviderEntryPolicy.kt", "cloud/ProviderFactory.kt"):
        dest = tmp_path / rel / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(ROOT / rel / name, dest)
    assert run_android_minda_defaults_smoke(tmp_path)["passed"]
    p = tmp_path / rel / "settings/LolaProviderSettingsScreen.kt"
    p.write_text(p.read_text().replace('var baseUrl by remember { mutableStateOf("") }', 'var baseUrl by remember { mutableStateOf("https://api.openai.com/v1") }'))
    (tmp_path / rel / "cloud/MindaProviderDefaults.kt").write_text("object MindaProviderDefaults")
    result = run_android_minda_defaults_smoke(tmp_path)
    checks = {c["check"]: c["ok"] for c in result["checks"]}
    assert not checks["legacy_defaults_removed"]
    assert not checks["settings_no_paid_default"]
