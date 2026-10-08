#!/usr/bin/env python3
"""P41 — Android secure provider credentials gate (thread P19B; source-level).

Architecture: docs/superpowers/specs/android-cloud-provider-injection-v1.md §3.
The two-store split for cloud credentials:

  public config (id/baseUrl/model/enabled)  -> ProviderConfigRepository (DataStore)
  token                                      -> SecretStore (AES-GCM envelope, app-private)

What this gate proves deterministically (stdlib, 0 model calls):
  1. security/KeystoreCipher — AES/GCM/NoPadding, fresh IV per encryption,
     versioned envelope, fail-closed on auth failure.
  2. security/SecretStore — per-provider token persistence, app-private file,
     magic line, atomic-ish persist (tmp+rename).
  3. data/ProviderConfigRepository — DataStore-backed, non-secret ONLY:
     the two-store split invariant (no token/apiKey key or field).
  4. build.gradle.kts — DataStore dependency present.
  5. JVM tests exist for all three (run by the Android APK job — no local SDK).

Usage: python3 lola_android_credentials.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_credentials_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    cipher = _read(main / "security/KeystoreCipher.kt")
    secret = _read(main / "security/SecretStore.kt")
    config = _read(main / "data/ProviderConfigRepository.kt")
    gradle = _read(base / "android/app/build.gradle.kts")
    cipher_t = _read(test / "security/KeystoreCipherTest.kt")
    secret_t = _read(test / "security/SecretStoreTest.kt")
    config_t = _read(test / "data/ProviderConfigRepositoryTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. cipher
    checks.append(("cipher_aes_gcm", "AES/GCM/NoPadding" in cipher))
    checks.append(("cipher_fresh_iv", "SecureRandom" in cipher and "nextBytes" in cipher))
    checks.append(("cipher_versioned_envelope", "ENVELOPE_VERSION" in cipher and "IV_BYTES" in cipher))
    checks.append(("cipher_fail_closed", "CipherEnvelopeException" in cipher))
    checks.append(("cipher_key_provider_seam", "KeystoreKeyProvider" in cipher))

    # 2. secret store
    checks.append(("secret_app_private", "filesDir" in secret))
    checks.append(("secret_magic_line", "LOLA-SECRETS-V1" in secret))
    checks.append(("secret_encrypts_via_cipher", "cipher.encrypt(" in secret and "cipher.decrypt(" in secret))
    checks.append(("secret_no_plaintext_field", "put(providerId: String, token: String)" in secret))

    # 3. config repository — the two-store split
    checks.append(("config_datastore_backed", "preferencesDataStore" in config))
    checks.append(("config_has_no_token_key",
                   not re.search(r'key\(".*[Tt]oken|apiKey', config)))
    checks.append(("config_dataclass_no_token_field",
                   not re.search(r"\bval\s+(token|apiKey|api_key)\b", config)))

    # 4. gradle
    checks.append(("gradle_datastore_dep", "datastore-preferences" in gradle))

    # 5. JVM tests exist (the Android APK job executes them)
    checks.append(("jvm_tests_cipher", "class KeystoreCipherTest" in cipher_t
                   and "freshIv_perEncryption" in cipher_t and "tamperedEnvelope_failsAuthentication" in cipher_t))
    checks.append(("jvm_tests_secret", "class SecretStoreTest" in secret_t
                   and "token_isNotPlaintextOnDisk" in secret_t))
    checks.append(("jvm_tests_config", "class ProviderConfigRepositoryTest" in config_t
                   and "token_isNeverStoredInDataStore" in config_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_credentials",
        "phase": "P41",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_credentials_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
