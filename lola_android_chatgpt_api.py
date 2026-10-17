"""
Lola Android — ChatGPT API slice (Anam: "please add chatgpt api").

The OpenAI (ChatGPT) preset + transport already existed (cloud/attachments
slice), but a saved ChatGPT key was decorative while a GGUF model was
loaded: routing was LOCAL_ONLY/AUTO/HYBRID and AUTO is LOCAL-FIRST, and the
provider ORDER was the DataStore key order — alphabetical (groq, minda,
openai) — so "team first" was a coin flip. This slice makes ChatGPT primary
ON THE USER'S TERMS:

  1. CLOUD routing mode — explicit cloud-first; local is the honest
     fallback (marked "[cloud down → answered on-device]", needsRecheck),
     never the default. No provider configured → typed NoProviderAvailable
     ("set a key in Provider"), never a fake answer. Picking CLOUD is the
     consent to upload — AUTO's LocalPreferred gate stays AUTO-only.
  2. Provider priority — ProviderConfig.priority (lower = first, default
     100, tie-broken by id). enabledConfigs() returns PRIORITY ORDER, so
     the CLOUD chip and the AUTO fallback both honor it. Settings: a
     Priority field (presets prefill team=1, openai=2, groq=3), the
     configured list shows "p<n>".
  3. Scrollable preset row — 3 presets overflowed a phone; the row scrolls
     so "OpenAI (ChatGPT)" is always reachable.

Source-level gate (stdlib only, 0 model calls). The Kotlin behaviour is
exercised by the JVM tests: IntelligenceRouterTest (cloud* cases) +
ProviderConfigRepositoryTest (priority_* cases) in the Android APK job.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

MAIN = "android/app/src/main/java/com/msa/lola"
TEST = "android/app/src/test/java/com/msa/lola"


def _read(p: Path) -> str:
    return p.read_text(encoding="utf-8") if p.exists() else ""


def run_android_chatgpt_api_smoke(root: Path | None = None) -> dict:
    base = Path(root) if root else Path(__file__).resolve().parent
    router = _read(base / f"{MAIN}/engine/IntelligenceRouter.kt")
    repo = _read(base / f"{MAIN}/data/ProviderConfigRepository.kt")
    presets = _read(base / f"{MAIN}/cloud/CloudProviderPresets.kt")
    settings = _read(base / f"{MAIN}/settings/LolaProviderSettingsScreen.kt")
    rtest = _read(base / f"{TEST}/engine/IntelligenceRouterTest.kt")
    ttest = _read(base / f"{TEST}/data/ProviderConfigRepositoryTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. RoutingMode gains CLOUD (appended last — positional callers keep
    #    their meaning; the enum is only ever referenced by name).
    checks.append(("mode_enum_cloud",
                   "enum class RoutingMode" in router
                   and "CLOUD" in router.split("enum class RoutingMode", 1)[1][:80]))

    # 2. CLOUD branch: explicit cloud-first, local fallback, honest errors.
    checks.append(("cloud_branch_exists", "if (mode == RoutingMode.CLOUD)" in router))
    # The CLOUD branch is BEFORE the local-first path (cloud answers even
    # when local is ready) — and its segment carries NO LocalPreferred gate
    # (explicit choice = consent to upload).
    pos_cloud = router.find("if (mode == RoutingMode.CLOUD)")
    # rfind: the CLOUD branch contains its OWN `if (localHealth.ready)`
    # (the fallback); the main local-first path is the LAST occurrence.
    pos_localfirst = router.rfind("if (localHealth.ready)")
    cloud_seg = (router[pos_cloud:pos_localfirst]
                 if pos_cloud != -1 and pos_localfirst != -1 else "")
    checks.append(("cloud_before_local_first", pos_cloud != -1 and pos_localfirst != -1
                   and pos_cloud < pos_localfirst))
    checks.append(("cloud_has_no_privacy_gate",
                   "LocalPreferred" not in cloud_seg and "privacyClassifier" not in cloud_seg))
    checks.append(("cloud_tries_external_first",
                   "return c.generate(request, cancellation)" in cloud_seg
                   and "throw e" in cloud_seg))  # P45: a Stop is not a failover
    checks.append(("cloud_local_fallback_honest",
                   "answered on-device" in cloud_seg
                   and "needsRecheck = true" in cloud_seg
                   and "localHealth.ready" in cloud_seg))
    checks.append(("cloud_no_provider_typed_error",
                   'NoProviderAvailable("Cloud mode: no provider configured' in router))
    # Existing modes untouched (AUTO's gate stays AUTO-only).
    checks.append(("auto_privacy_gate_intact",
                   "sensitivity is PrivacySensitivity.Sensitive" in router
                   and "throw LocalPreferred(sensitivity.reasons)" in router))

    # 3. Provider priority: field + persistence + ordered enabledConfigs.
    checks.append(("config_priority_field",
                   "val priority: Int = 100" in repo))
    checks.append(("priority_persisted",
                   "intPreferencesKey(\"provider.${config.id}.priority\")" in repo
                   and "p[intPreferencesKey(\"provider.$providerId.priority\")] ?: 100" in repo))
    checks.append(("priority_removed_on_delete",
                   'p.remove(intPreferencesKey("provider.$providerId.priority"))' in repo))
    checks.append(("enabled_configs_priority_ordered",
                   ".sortedWith(compareBy({ it.priority }, { it.id }))" in repo))

    # 4. Presets carry an explicit priority (team first — the documented
    #    intent, previously only display order).
    checks.append(("preset_priority_field", "val priority: Int" in presets))
    checks.append(("preset_team_first",
                   "priority = 1" in presets and "priority = 2" in presets
                   and "priority = 3" in presets))

    # 5. Settings UI: priority field, prefilled by presets, shown on the
    #    configured rows, scrollable preset row.
    checks.append(("settings_priority_field",
                   "priorityText" in settings
                   and "Priority (lower = first)" in settings))
    checks.append(("settings_priority_save",
                   "priorityText.toIntOrNull() ?: 100" in settings))
    checks.append(("settings_priority_prefill",
                   "priorityText = preset.priority.toString()" in settings
                   and "priorityText = cfg.priority.toString()" in settings))
    checks.append(("settings_priority_visible",
                   "cfg.priority" in settings))
    checks.append(("settings_presets_scrollable",
                   "horizontalScroll(rememberScrollState())" in settings
                   and "import androidx.compose.foundation.horizontalScroll" in settings))

    # 6. JVM tests pin the behaviour (run in the Android APK job).
    checks.append(("router_cloud_tests",
                   "cloudAnswersFromCloudEvenWhenLocalIsReady" in rtest
                   and "cloudFallsBackToHealthyLocalWithHonestMarker" in rtest
                   and "cloudWithNothingConfiguredThrowsHonestError" in rtest
                   and "cloudTriesProvidersInGivenOrder" in rtest))
    checks.append(("repo_priority_tests",
                   "priority_roundTripsAndOrdersEnabledConfigs" in ttest
                   and "priority_removedOnDelete" in ttest))

    passed = sum(1 for _, ok in checks if ok)
    return {
        "module": "lola_android_chatgpt_api",
        "phase": "chatgpt-api-primary",
        "passed": all(ok for _, ok in checks),
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    result = run_android_chatgpt_api_smoke()
    print(json.dumps(result, indent=2))
    sys.exit(0 if result["passed"] else 1)
