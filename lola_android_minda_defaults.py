#!/usr/bin/env python3
"""Minda default cloud-provider gate (source-level; thread follow-up to P42).

Context: the gap analysis (2026-10-14) vs the team's self-hosted Minda endpoint
(audited live: OpenAI-compatible, Qwen 27B FP8 via vLLM+LiteLLM, 512K input
context) showed the provider settings screen still prefilled the PAID default
(`https://api.openai.com/v1` + `gpt-4o-mini`), so a fresh install pointed cloud
fallback at OpenAI. This phase defaults the one-tap prefill to Minda.

Architecture invariant preserved: providers are only INJECTED when the user has
explicitly SAVED an enabled config + a non-blank token (ProviderFactory skip
policy). Changing the prefill therefore changes what the form SHOWS, not what
the app ships — a misconfigured app still degrades to local, never to a dead
cloud call.

What this gate proves deterministically (stdlib, 0 model calls):
  1. cloud/MindaProviderDefaults — the single source of truth exists and pins
     the https base URL, the id, and the model name.
  2. settings/LolaProviderSettingsScreen — the prefill fields read the Minda
     constants (NOT the old OpenAI literals) and still enforce the
     require-id/model + separate-store Save flow.

Usage: python3 lola_android_minda_defaults.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_minda_defaults_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"

    defaults = _read(main / "cloud/MindaProviderDefaults.kt")
    settings = _read(main / "settings/LolaProviderSettingsScreen.kt")

    checks: list[tuple[str, bool]] = []

    # 1. the single source of truth
    checks.append(("minda_defaults_object",
                   "object MindaProviderDefaults" in defaults))
    checks.append(("minda_defaults_https_base",
                   "https://minda.cyberaman.my/v1" in defaults))
    checks.append(("minda_defaults_model",
                   "llm_model_fp8" in defaults))
    checks.append(("minda_defaults_id",
                   'const val ID: String = "minda"' in defaults))

    # 2. the settings screen reads the constants for the prefill
    checks.append(("settings_imports_minda",
                   "import com.msa.lola.cloud.MindaProviderDefaults" in settings))
    checks.append(("settings_prefill_id",
                   "mutableStateOf(MindaProviderDefaults.ID)" in settings))
    checks.append(("settings_prefill_baseurl",
                   "mutableStateOf(MindaProviderDefaults.BASE_URL)" in settings))
    checks.append(("settings_prefill_model",
                   "mutableStateOf(MindaProviderDefaults.MODEL)" in settings))

    # 3. the old paid default is gone from the prefill (still allowed in tests)
    checks.append(("settings_openai_default_removed",
                   "api.openai.com" not in settings and "gpt-4o-mini" not in settings))

    # 4. the explicit Save flow is intact (prefill does not auto-inject)
    checks.append(("settings_still_requires_id_model",
                   "id.isBlank() || model.isBlank()" in settings))
    checks.append(("settings_separate_stores_intact",
                   "configRepo.save(" in settings and "secrets.put(" in settings))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_minda_defaults",
        "phase": "minda-defaults",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_minda_defaults_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
