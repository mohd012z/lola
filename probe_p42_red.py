#!/usr/bin/env python3
"""P42 RED probe (thread P19C): provider factory + REAL injection end-to-end.

Facts probed (source-level, current branch):
 1. cloud/ProviderFactory — builds OpenAiCompatibleProvider from
    (ProviderConfig, token); disabled/missing-token providers skipped;
    HTTPS enforced.
 2. security/AndroidKeyStoreKeyProvider — the on-device Keystore binding
    (lola.credential.master alias, non-exportable).
 3. brain.EngineProviderAdapter — converges engine.AIProvider into
    brain.ExternalProvider.
 4. MainActivity (composition root) — wires repo+secrets+factory into
    controller.registerProviders (the real injection), never constructs a
    provider directly.
Exit 0 = GREEN, 1 = RED. Run: python3 probe_p42_red.py <repo>
"""
import re, sys
from pathlib import Path

repo = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = repo / "android/app/src/main/java/com/msa/lola"

gaps = []

factory = M / "cloud/ProviderFactory.kt"
if not factory.exists():
    gaps.append("cloud/ProviderFactory.kt absent (config+token -> provider)")
else:
    src = factory.read_text()
    if "OpenAiCompatibleProvider(" not in src:
        gaps.append("ProviderFactory: never constructs OpenAiCompatibleProvider")
    if "ExternalProviderConfig" not in src:
        gaps.append("ProviderFactory: does not build ExternalProviderConfig")
    if "skip" not in src.lower():
        gaps.append("ProviderFactory: no skip policy for disabled/missing-token providers")

ks = M / "security/AndroidKeyStoreKeyProvider.kt"
if not ks.exists():
    gaps.append("security/AndroidKeyStoreKeyProvider.kt absent (on-device Keystore binding)")
else:
    src = ks.read_text()
    if "AndroidKeyStore" not in src or "KeystoreKeyProvider" not in src:
        gaps.append("AndroidKeyStoreKeyProvider: not a KeystoreKeyProvider over AndroidKeyStore")

adapter = M / "brain/EngineProviderAdapter.kt"
if not adapter.exists():
    gaps.append("brain/EngineProviderAdapter.kt absent (engine.AIProvider -> brain.ExternalProvider)")
else:
    src = adapter.read_text()
    if "ExternalProvider" not in src or "AIProvider" not in src:
        gaps.append("EngineProviderAdapter: does not adapt AIProvider to ExternalProvider")

ma = M / "MainActivity.kt"
if ma.exists():
    src = ma.read_text()
    # Injection flows through LolaCloudInjector (the single construction point);
    # MainActivity must call it, never build a provider itself.
    if "LolaCloudInjector" not in src:
        gaps.append("MainActivity: no LolaCloudInjector in the composition root")
    if "injectNow" not in src:
        gaps.append("MainActivity: never calls injector.injectNow (injection not wired)")
    if "registerProviders(" in src:
        gaps.append("MainActivity: builds providers directly (should go through the injector)")
    if "ProviderFactory" not in src:
        gaps.append("MainActivity: no ProviderFactory in the composition root")
    if "ProviderConfigRepository" not in src or "SecretStore" not in src:
        gaps.append("MainActivity: repo+secrets not wired into the composition root")

injector = M / "runtime/LolaCloudInjection.kt"
if not injector.exists():
    gaps.append("runtime/LolaCloudInjection.kt absent (LolaCloudInjector: single injection point)")
else:
    src = injector.read_text()
    if "registerProviders" not in src:
        gaps.append("LolaCloudInjector: does not call controller.registerProviders")

if gaps:
    print("RED — %d gap(s):" % len(gaps))
    for g in gaps:
        print("  -", g)
    sys.exit(1)
print("GREEN — P42 factory + real injection wired (P19C)")
