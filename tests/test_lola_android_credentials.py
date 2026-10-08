"""P41 — Android secure provider credentials gate tests.

Source-level gate: the two-store split (DataStore = public config, SecretStore =
AES-GCM token envelope) is proven by the JVM tests in the Android APK job; these
tests prove the gate itself detects the layer and fails when it regresses.
"""
from __future__ import annotations

import tempfile
from pathlib import Path

from lola_android_credentials import run_android_credentials_smoke

REPO = Path(__file__).resolve().parents[1]


def _check_map(result: dict) -> dict:
    return {c["check"]: c["ok"] for c in result["checks"]}


def test_smoke_passes_on_current_tree():
    r = run_android_credentials_smoke()
    assert r["passed"], r
    assert r["model_calls"] == 0
    m = _check_map(r)
    assert m["cipher_aes_gcm"]
    assert m["secret_app_private"]
    assert m["config_datastore_backed"]
    assert m["config_has_no_token_key"]
    assert m["gradle_datastore_dep"]


def test_missing_security_package_fails():
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        (tree / "android/app").mkdir(parents=True)
        (tree / "android/app/build.gradle.kts").write_text(
            'dependencies { implementation("androidx.datastore:datastore-preferences:1.1.6") }\n',
            encoding="utf-8")
        (tree / "android/app/src/main/java/com/msa/lola").mkdir(parents=True)
        (tree / "android/app/src/test/java/com/msa/lola").mkdir(parents=True)
        r = run_android_credentials_smoke(tree)
        m = _check_map(r)
        assert not r["passed"]
        assert not m["cipher_aes_gcm"]
        assert not m["secret_app_private"]
        assert not m["config_datastore_backed"]
        assert m["gradle_datastore_dep"]  # gradle check independent of sources
        assert len(r["checks"]) == 16


def test_config_with_token_field_fails_the_split_invariant():
    def _scaffold(tree: Path, config_src: str):
        (tree / "android/app").mkdir(parents=True)
        (tree / "android/app/build.gradle.kts").write_text(
            'implementation("androidx.datastore:datastore-preferences:1.1.6")\n', encoding="utf-8")
        (tree / "android/app/src/main/java/com/msa/lola/security").mkdir(parents=True)
        (tree / "android/app/src/main/java/com/msa/lola/data").mkdir(parents=True)
        (tree / "android/app/src/test/java/com/msa/lola/security").mkdir(parents=True)
        (tree / "android/app/src/test/java/com/msa/lola/data").mkdir(parents=True)
        (tree / "android/app/src/main/java/com/msa/lola/security/KeystoreCipher.kt").write_text(
            "class KeystoreCipher : KeystoreKeyProvider {\n"
            "  companion object { const val ENVELOPE_VERSION = 1; const val IV_BYTES = 12 }\n"
            "  private val r = SecureRandom()\n"
            "  fun encrypt(b: ByteArray): ByteArray { r.nextBytes(ByteArray(12)); return b }\n"
            "  fun decrypt(b: ByteArray): ByteArray = b\n"
            "  class CipherEnvelopeException : RuntimeException()\n"
            "}\n"
            "interface KeystoreKeyProvider {}\n", encoding="utf-8")
        (tree / "android/app/src/main/java/com/msa/lola/security/SecretStore.kt").write_text(
            "class SecretStore(filesDir: Any) {\n"
            "  companion object { const val M = \"LOLA-SECRETS-V1\" }\n"
            "  fun put(providerId: String, token: String) = Unit\n"
            "  fun get(providerId: String): String? = null\n"
            "}\n", encoding="utf-8")
        (tree / "android/app/src/main/java/com/msa/lola/data/ProviderConfigRepository.kt").write_text(
            config_src, encoding="utf-8")
        (tree / "android/app/src/test/java/com/msa/lola/security/KeystoreCipherTest.kt").write_text(
            "class KeystoreCipherTest {\n"
            "  fun freshIv_perEncryption() {}\n"
            "  fun tamperedEnvelope_failsAuthentication() {}\n"
            "}\n", encoding="utf-8")
        (tree / "android/app/src/test/java/com/msa/lola/security/SecretStoreTest.kt").write_text(
            "class SecretStoreTest { fun token_isNotPlaintextOnDisk() {} }\n", encoding="utf-8")
        (tree / "android/app/src/test/java/com/msa/lola/data/ProviderConfigRepositoryTest.kt").write_text(
            "class ProviderConfigRepositoryTest { fun token_isNeverStoredInDataStore() {} }\n",
            encoding="utf-8")

    good_config = (
        "class ProviderConfigRepository {\n"
        "  data class ProviderConfig(val id: String, val baseUrl: String, val model: String, val enabled: Boolean)\n"
        "  fun prefs() = preferencesDataStore\n"
        "}\n"
    )
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        _scaffold(tree, good_config)
        r = run_android_credentials_smoke(tree)
        assert _check_map(r)["config_has_no_token_key"]
        assert _check_map(r)["config_dataclass_no_token_field"]

    bad_config = (
        "class ProviderConfigRepository {\n"
        "  data class ProviderConfig(val id: String, val baseUrl: String, val model: String, val apiKey: String)\n"
        "  fun prefs() = preferencesDataStore\n"
        "}\n"
    )
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        _scaffold(tree, bad_config)
        r = run_android_credentials_smoke(tree)
        m = _check_map(r)
        assert not m["config_dataclass_no_token_field"], m
        assert not r["passed"]
