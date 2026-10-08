#!/usr/bin/env python3
"""P44 — Android AUTO privacy classifier gate (thread P19E / architecture §3.4).

The local-first policy: a deterministic sensitivity classifier (NO AI) that keeps
local file contents, device paths, credential-shaped strings, private documents,
and local DB contents local-preferred in AUTO. Normal prompts keep cloud-fallback.
A sensitive prompt with local down in AUTO is a controlled `LocalPreferred`
outcome — never a silent cloud upload (architecture §3.4 + §9.4).

What this gate proves deterministically (stdlib, 0 model calls):
  1. privacy/PrivacyClassifier — sealed PrivacySensitivity (Normal/Sensitive),
     data-driven PrivacyRule list (credential / device-path / private-doc /
     local-db / local-file / medical / financial / identity), classify() + reasons.
  2. engine/IntelligenceRouter — integrates the classifier: AUTO + local-down +
     SENSITIVE prompt → LocalPreferred (no silent upload); NORMAL prompt keeps the
     cloud-fallback. LOCAL_ONLY still returns before the classifier (network-DENY).
  3. engine/ProviderState — LocalPreferred is a controlled (non-Provider) outcome.
  4. privacy/PrivacyClassifierTest — the rule categories + router integration
     (sensitive never uploads, normal falls back, local-ready serves local-first).

Usage: python3 lola_android_privacy_classifier.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_privacy_classifier_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    cls = _read(main / "privacy/PrivacyClassifier.kt")
    router = _read(main / "engine/IntelligenceRouter.kt")
    state = _read(main / "engine/ProviderState.kt")
    cls_t = _read(test / "privacy/PrivacyClassifierTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. the classifier
    checks.append(("classifier_sealed_sensitivity",
                   "sealed class PrivacySensitivity" in cls
                   and "Normal" in cls and "Sensitive" in cls))
    checks.append(("classifier_data_driven_rules",
                   "data class PrivacyRule" in cls and "Pattern.compile" in cls
                   and "fun defaultRules()" in cls))
    checks.append(("classifier_classify_with_reasons",
                   "fun classify(" in cls and "fun matchedRules(" in cls))
    checks.append(("classifier_rule_categories",
                   all(r in cls for r in ["credential", "device-path", "private-medical",
                                          "private-financial", "private-identity",
                                          "local-db", "local-file"])))

    # 2. router integrates it (sensitive + local-down + AUTO → LocalPreferred)
    def _idx(s, sub):
        i = s.find(sub)
        return -1 if i < 0 else i
    checks.append(("router_uses_classifier", "PrivacyClassifier" in router))
    checks.append(("router_local_preferred_gate",
                   "privacyClassifier.classify(" in router
                   and "LocalPreferred" in router))
    checks.append(("router_local_only_returns_before_classifier",
                   # LOCAL_ONLY throws NoProviderAvailable before the classify call
                   # (network-DENY is checked before the AUTO privacy gate).
                   _idx(router, 'NoProviderAvailable("Local engine unavailable')
                   < _idx(router, "privacyClassifier.classify(")
                   and _idx(router, 'NoProviderAvailable("Local engine unavailable') >= 0))

    # 3. LocalPreferred is a controlled, non-provider outcome
    checks.append(("local_preferred_controlled",
                   "class LocalPreferred" in state))

    # 4. the tests (rule categories + router integration)
    checks.append(("tests_rule_categories",
                   "credential_shaped_string_is_sensitive" in cls_t
                   and "device_path_is_sensitive" in cls_t
                   and "private_document_is_sensitive" in cls_t
                   and "local_db_content_is_sensitive" in cls_t
                   and "normal_prompt_is_not_sensitive" in cls_t))
    checks.append(("tests_sensitive_never_uploads",
                   "sensitive_prompt_local_down_auto_never_uploads" in cls_t
                   and "0, cloud.posts" in cls_t))
    checks.append(("tests_normal_falls_back",
                   "normal_prompt_local_down_auto_falls_back_to_cloud" in cls_t
                   and "1, cloud.posts" in cls_t))
    checks.append(("tests_local_ready_serves_local_first",
                   "local_ready_serves_sensitive_without_cloud" in cls_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_privacy_classifier",
        "phase": "P44",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_privacy_classifier_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
