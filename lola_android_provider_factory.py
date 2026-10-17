#!/usr/bin/env python3
"""P42 — Android provider factory + real injection gate (thread P19C; source-level).

Architecture: docs/superpowers/specs/android-cloud-provider-injection-v1.md §5/§8/§10.
The "cloud injection proper": the single construction point (ProviderFactory) and
the composition root that actually injects a configured provider into the router.

What this gate proves deterministically (stdlib, 0 model calls):
  1. cloud/ProviderFactory — constructs OpenAiCompatibleProvider from
     (ProviderConfig, token) via a ProviderTransport seam; skip policy for
     disabled / blank-token / non-https providers.
  2. runtime/LolaCloudInjector — the single injection point: repo+secrets+factory
     -> controller.registerProviders; nothing else builds a provider.
  3. MainActivity — composition root: wires the injector (never builds a provider
     directly, never references IntelligenceRouter, never calls registerProviders).
  4. security/AndroidKeyStoreKeyProvider — on-device Keystore binding
     (KeystoreKeyProvider over AndroidKeyStore, KEY_ALIAS).
  5. brain/EngineProviderAdapter — engine.AIProvider -> brain.ExternalProvider (§8).
  6. settings/LolaProviderSettingsScreen — masked token input + test-connection.
  7. chat/LolaLiveChatScreen — settings entry point.
  8. JVM tests exist: factory (transport-seam answers-a-chat + injected provider
     serves a request when local is down), adapter, Keystore binding.

Usage: python3 lola_android_provider_factory.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_provider_factory_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    factory = _read(main / "cloud/ProviderFactory.kt")
    injector = _read(main / "runtime/LolaCloudInjection.kt")
    ma = _read(main / "MainActivity.kt")
    ks = _read(main / "security/AndroidKeyStoreKeyProvider.kt")
    adapter = _read(main / "brain/EngineProviderAdapter.kt")
    settings = _read(main / "settings/LolaProviderSettingsScreen.kt")
    hub = _read(main / "settings/LolaSettingsHubScreen.kt")
    chat = _read(main / "chat/LolaLiveChatScreen.kt")
    probe = _read(main / "cloud/ProviderProbe.kt")
    factory_t = _read(test / "cloud/ProviderFactoryTest.kt")
    adapter_t = _read(test / "brain/EngineProviderAdapterTest.kt")
    ks_t = _read(test / "security/AndroidKeyStoreKeyProviderTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. factory = single construction point, with the transport seam + skip policy
    checks.append(("factory_constructs_openai_provider",
                   "OpenAiCompatibleProvider(" in factory and "ExternalProviderConfig" in factory))
    checks.append(("factory_transport_seam",
                   "ProviderTransport" in factory and "UrlConnectionTransport" in factory))
    checks.append(("factory_skip_policy",
                   "!config.enabled" in factory and "token.isBlank()" in factory
                   and 'startsWith("https://")' in factory))

    # 2. injector = the one place that calls registerProviders
    checks.append(("injector_calls_registerProviders", "registerProviders" in injector))
    checks.append(("injector_pairs_repo_secrets_factory",
                   "ProviderConfigRepository" in injector and "SecretStore" in injector
                   and "enabledConfigs()" in injector))

    # 3. MainActivity = dumb composition root (the P40 invariant is preserved)
    checks.append(("main_uses_injector", "LolaCloudInjector" in ma and "injectNow" in ma))
    checks.append(("main_no_direct_registerProviders", "registerProviders(" not in ma))
    checks.append(("main_no_direct_router", not re.search(r"IntelligenceRouter\s*\(", ma)))
    checks.append(("main_still_uses_controller", "LolaRuntimeController(localEngine)" in ma))

    # 4. on-device Keystore binding
    checks.append(("keystore_binding_present",
                   "class AndroidKeyStoreKeyProvider" in ks and "KeystoreKeyProvider" in ks
                   and "AndroidKeyStore" in ks and "KEY_ALIAS" in ks))
    checks.append(("keystore_nonexportable_gcm",
                   "setBlockModes(KeyProperties.BLOCK_MODE_GCM)" in ks
                   and "ENCRYPTION_PADDING_NONE" in ks and "setKeySize(256)" in ks))

    # 5. brain/engine convergence
    checks.append(("adapter_converges_abstractions",
                   "class EngineProviderAdapter" in adapter and "ExternalProvider" in adapter
                   and "AIProvider" in adapter and "GenerateRequest" in adapter))

    # 6. settings screen — masked token + test connection
    checks.append(("settings_masked_token",
                   "PasswordVisualTransformation" in settings and "secrets.put(" in settings))
    checks.append(("settings_test_connection",
                   "ProviderProbe" in settings and "Test connection" in settings
                   # Recheck #5 ("still the same"): a blank form field must test
                   # the SAVED token (SecretStore), not fail as "Not injectable".
                   and "secrets.get(id)" in settings and "token.ifBlank" in settings))
    # Recheck #5 (Anam screenshot: NetworkOnMainThreadException on Test
    # connection): the probe must run its network round-trip OFF the calling
    # (main) thread. The settings button launches on the main thread, so the
    # withContext is pinned INSIDE ProviderProbe (self-contained), and a JVM
    # test proves generate() ran on a different thread.
    probe_t = _read(test / "cloud/ProviderProbeTest.kt")
    checks.append(("probe_network_off_main_thread",
                   "withContext(Dispatchers.Default)" in probe
                   and "import kotlinx.coroutines.Dispatchers" in probe))
    checks.append(("probe_off_thread_jvm_test",
                   "class ProviderProbeTest" in probe_t
                   and "testRunsNetworkOffTheCallingThread" in probe_t
                   and "p.generateThread != calling" in probe_t))
    checks.append(("settings_separate_stores",
                   "configRepo.save(" in settings and "secrets.delete(" in settings))

    # 7. chat screen — settings entry point. Recheck #4 (UI declutter): the
    #    Provider button moved out of the chat header into the Settings hub;
    #    the provider screen is still opened FROM the chat screen (now via
    #    the hub), so pin the hub-routed flag instead of the old showSettings.
    checks.append(("chat_settings_entry",
                   "LolaProviderSettingsScreen" in chat and "showProvidersFromHub" in chat
                   and "onManageProviders" in hub))

    # 8. JVM tests exist (executed in the Android APK job — no local SDK)
    checks.append(("jvm_tests_factory_transport",
                   "class ProviderFactoryTest" in factory_t
                   and "FakeTransport" in factory_t
                   and "configured provider answers a chat via the transport seam" in factory_t))
    checks.append(("jvm_tests_injection_serves_chat",
                   "injected_provider_answers_when_local_unavailable" in factory_t))
    checks.append(("jvm_tests_adapter",
                   "class EngineProviderAdapterTest" in adapter_t
                   and "unavailable placeholder stays fail-closed" in adapter_t))
    checks.append(("jvm_tests_keystore_binding",
                   "class AndroidKeyStoreKeyProviderTest" in ks_t
                   and "envelope_roundTrips_through_KeystoreMasterKey" in ks_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_provider_factory",
        "phase": "P42",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_provider_factory_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
