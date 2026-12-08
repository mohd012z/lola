#!/usr/bin/env python3
"""Historical module name retained for stack compatibility; checks neutral provider setup."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent

def run_android_minda_defaults_smoke(root=None):
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    def read(path):
        p = main / path
        return p.read_text(encoding="utf-8") if p.exists() else ""
    settings = read("settings/LolaProviderSettingsScreen.kt")
    policy = read("cloud/ProviderEntryPolicy.kt")
    factory = read("cloud/ProviderFactory.kt")
    checks = [
        ("legacy_defaults_removed", not (main / "cloud/MindaProviderDefaults.kt").exists() and "MindaProviderDefaults" not in settings),
        ("settings_empty_fields", all(f'var {field} by remember {{ mutableStateOf("") }}' in settings for field in ("id","baseUrl","model"))),
        ("settings_no_paid_default", "api.openai.com" not in settings and "gpt-4o-mini" not in settings),
        ("settings_editable_id", "enabled = id.isNotBlank()" not in settings.split("value = baseUrl")[0]),
        ("explicit_save", "id.isBlank() || model.isBlank() || baseUrl.isBlank()" in settings and "configRepo.save(" in settings and "secrets.put(" in settings),
        ("provider_filter_retained", "object ProviderEntryPolicy" in policy and 'uri.scheme == "https"' in policy and 'host != "minda.cyberaman.my"' in policy and "ProviderEntryPolicy.allowed(config.id, config.baseUrl)" in factory and settings.count("ProviderEntryPolicy.allowed(id, baseUrl)") >= 2),
    ]
    return {"module": "lola_android_minda_defaults", "phase": "neutral-provider-settings", "passed": all(ok for _,ok in checks), "checks": [{"check": n, "ok": ok} for n,ok in checks], "model_calls": 0}

if __name__ == "__main__":
    import json
    result = run_android_minda_defaults_smoke()
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result["passed"] else 1)
