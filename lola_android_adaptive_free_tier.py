#!/usr/bin/env python3
"""P49 — adaptive free-tier routing gate (source-level; M2 on-device).

Context: the freellmapi study (2026-10-28, vibe repo
studies/2026-10-28-freellmapi-*.md) showed the on-device LLM router needs
ADAPTIVE cloud fallback — the existing P43–P47 IntelligenceRouter iterated
configured providers in static DataStore order and had no notion of a provider
that just 429'd, no pacing against a free tier's documented limits, and no
one-tap path onto the free tiers (only the Minda prefill existed).

This phase (M2) ports the freellmapi router mechanisms into lola's P19 stack:
  * engine/AdaptivePenalty — 429 penalty + 90s cooldown + time decay
    (yawo/freellmapi-proxy server-rs router.rs, ported)
  * engine/QuotaGuard — 4-window (RPM/TPM/RPD/TPD) pre-network pacing
    (tashfeenahmed/freellmapi quota engine, ~4-chars/token estimate)
  * engine/IntelligenceRouter — pickExternal now sorts by (penalty, order) and
    SKIPS in-cooldown providers; the fallback loop paces via QuotaGuard,
    records penalties on typed failures, and erodes them on success.
    LOCAL-first + LOCAL_ONLY + sensitivity policy are byte-for-byte unchanged.
  * cloud/FreeLlmPresets — the no-card free tiers from the
    open-free-llm-api/awesome-freellm-apis catalog (verified 2026-10-28) as
    settings prefills + the quota pacing table.
  * runtime/LolaRuntimeController — registerProviders seeds quota guards for
    preset ids and forgets state for removed ids.
  * settings/LolaProviderSettingsScreen — one-tap preset chips (Minda pattern).

This gate is SOURCE-LEVEL by design: the Kotlin behavior is proven by the JVM
unit tests (AdaptiveRoutingPolicyTest, FreeLlmPresetsTest) executed by the
Android APK CI job. What this module proves, deterministically and with zero
model calls:

  1. AdaptivePenalty: the penalty constants, cap, cooldown, and decay.
  2. QuotaGuard: the 4 windows, ~4-chars/token estimate, pre-acquire check.
  3. IntelligenceRouter: the adaptive pickExternal ordering + cooldown skip +
     quota gate + penalty recording + the P43 contract lines preserved
     (pickExternal, isWorthAttempting, LOCAL_ONLY message, typed catches).
  4. FreeLlmPresets: the object + the catalog base URLs + quotaFor table.
  5. Controller: quota seeding on registerProviders + forget on removal.
  6. Settings: the preset chips.
  7. The JVM tests exist (executed by the Android job).

stdlib only. Usage: python3 lola_android_adaptive_free_tier.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent

ENGINE = "android/app/src/main/java/com/msa/lola/engine"
CLOUD = "android/app/src/main/java/com/msa/lola/cloud"
RUNTIME = "android/app/src/main/java/com/msa/lola/runtime"
SETTINGS = "android/app/src/main/java/com/msa/lola/settings"
TEST_ENGINE = "android/app/src/test/java/com/msa/lola/engine"
TEST_CLOUD = "android/app/src/test/java/com/msa/lola/cloud"


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_adaptive_free_tier_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT

    penalty = _read(base / f"{ENGINE}/AdaptivePenalty.kt")
    quota = _read(base / f"{ENGINE}/QuotaGuard.kt")
    router = _read(base / f"{ENGINE}/IntelligenceRouter.kt")
    presets = _read(base / f"{CLOUD}/FreeLlmPresets.kt")
    controller = _read(base / f"{RUNTIME}/LolaRuntimeController.kt")
    settings = _read(base / f"{SETTINGS}/LolaProviderSettingsScreen.kt")
    test_policy = _read(base / f"{TEST_ENGINE}/AdaptiveRoutingPolicyTest.kt")
    test_presets = _read(base / f"{TEST_CLOUD}/FreeLlmPresetsTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. AdaptivePenalty — the freellmapi penalty/cooldown/decay mechanism
    checks.append(("penalty_file_present", bool(penalty)))
    checks.append(("penalty_constants",
                   "PENALTY_RATE_LIMITED = 10" in penalty
                   and "PENALTY_TRANSIENT = 3" in penalty
                   and "PENALTY_CAP = 100" in penalty
                   and "COOLDOWN_MS = 90_000L" in penalty))
    checks.append(("penalty_cooldown_api",
                   "fun onRateLimited" in penalty and "fun inCooldown" in penalty
                   and "fun onSuccess" in penalty))
    checks.append(("penalty_decay", "DECAY_STEP_MS = 60_000L" in penalty
                   and "fun decay(elapsedMs: Long" in penalty))

    # 2. QuotaGuard — 4-window pre-network pacing
    checks.append(("quota_file_present", bool(quota)))
    checks.append(("quota_four_windows",
                   "rpm: Int" in quota and "tpm: Int" in quota
                   and "rpd: Int" in quota and "tpd: Long" in quota
                   and "MINUTE_MS = 60_000L" in quota and "DAY_MS = 86_400_000L" in quota))
    checks.append(("quota_token_estimate",
                   "CHARS_PER_TOKEN = 4" in quota
                   and "fun estimateTokens(text: String): Int" in quota))
    checks.append(("quota_try_acquire", "fun tryAcquire(estimatedTokens: Int" in quota))

    # 3. IntelligenceRouter — adaptive ordering + preserved P43 contract
    checks.append(("router_file_present", bool(router)))
    checks.append(("router_adaptive_ordering",
                   "penaltyFor(p.id).inCooldown()" in router
                   and "sortedWith(compareBy({ penaltyFor(it.second.id).value }, { it.first }))" in router))
    checks.append(("router_quota_gate",
                   "guard.tryAcquire(est)" in router
                   and "QuotaGuard.estimateTokens" in router))
    checks.append(("router_penalty_recording",
                   "p.onRateLimited()" in router
                   and "p.onTransient()" in router
                   and "penaltyFor(c.id).onSuccess()" in router))
    # P43 contract lines MUST survive (the P43 gate reads this same file)
    checks.append(("router_p43_contract_preserved",
                   "fun pickExternal()" in router
                   and "isWorthAttempting" in router
                   and 'NoProviderAvailable("Local engine unavailable' in router
                   and "mode == RoutingMode.LOCAL_ONLY" in router
                   and "catch (e: ProviderFailure)" in router
                   and "classifyProviderFailure(e)" in router))
    # P45 cancel-propagation must survive the rewritten loop
    checks.append(("router_cancel_propagation_preserved",
                   "catch (e: Cancelled)" in router and "throw e" in router))
    # adaptive state is process-lifetime (the controller rebuilds the router)
    checks.append(("router_companion_registries",
                   "companion object" in router
                   and "penaltyRegistry" in router and "quotaRegistry" in router
                   and "fun resetPenalties" in router))

    # 4. FreeLlmPresets — the catalog data
    checks.append(("presets_file_present", bool(presets)))
    checks.append(("presets_object", "object FreeLlmPresets" in presets))
    checks.append(("presets_catalog_urls",
                   "https://api.groq.com/openai/v1" in presets
                   and "https://api.cerebras.ai/v1" in presets
                   and "https://api.mistral.ai/v1" in presets
                   and "https://openrouter.ai/api/v1" in presets
                   and "https://integrate.api.nvidia.com/v1" in presets))
    checks.append(("presets_minda_primary",
                   "MindaProviderDefaults.ID" in presets
                   and "MindaProviderDefaults.BASE_URL" in presets))
    checks.append(("presets_quota_table",
                   "fun quotaFor(id: String): Pair<Int, Int>?" in presets))
    checks.append(("presets_openrouter_free_suffix",
                   # a paid model id would bill — at least the OpenRouter entry
                   # must carry the `:free` tag
                   ":free" in presets))

    # 5. Controller — quota seeding + forget on removal
    checks.append(("controller_seeds_quota",
                   "FreeLlmPresets.quotaFor(p.id)" in controller
                   and "IntelligenceRouter.noteQuota(p.id, quota)" in controller))
    checks.append(("controller_forgets_removed",
                   "IntelligenceRouter.forget(p.id)" in controller))
    # P40 pinned line must survive (the controller gate reads this file)
    checks.append(("controller_p40_router_ownership_preserved",
                   "IntelligenceRouter(local, external)" in controller
                   and "fun registerProviders(providers: List<AIProvider>)" in controller))

    # 6. Settings — the one-tap preset chips
    checks.append(("settings_preset_chips",
                   "FreeLlmPresets" in settings
                   and "FreeLlmPresets.ALL.forEach" in settings
                   and "preset.baseUrl" in settings and "preset.model" in settings))

    # 7. JVM tests exist (executed by the Android APK CI job)
    checks.append(("test_policy_present",
                   "class AdaptiveRoutingPolicyTest" in test_policy
                   and "IntelligenceRouter.resetPenalties()" in test_policy
                   and "penaltyIncreasesOnRateLimitAndDecreasesOnSuccess" in test_policy
                   and "routerSkipsProviderInCooldown" in test_policy
                   and "routerQuotaGuardRejectsBeforeNetwork" in test_policy))
    checks.append(("test_presets_present",
                   "class FreeLlmPresetsTest" in test_presets
                   and "knownFreeEndpointsArePinned" in test_presets
                   and "quotaForResolvesEveryNonMindaPreset" in test_presets))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_adaptive_free_tier",
        "phase": "P49",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_adaptive_free_tier_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
