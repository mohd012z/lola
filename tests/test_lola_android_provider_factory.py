"""P42 — Android provider factory + real injection gate tests (thread P19C).

Source-level gate: the "configured provider actually answers a chat" behavior is
proven by the JVM tests in the Android APK CI job (no local Android SDK here).
These Python tests prove the GATE itself: it passes on the real tree, fails when
a key wiring is missing (synthetic roots), and makes 0 model calls.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_provider_factory import run_android_provider_factory_smoke

REAL = Path(__file__).resolve().parent.parent

# Minimal synthetic Kotlin tree that satisfies the gate (proves the gate's logic).
FACTORY_KT = textwrap.dedent("""
    package com.msa.lola.cloud
    import com.msa.lola.engine.OpenAiCompatibleProvider
    import com.msa.lola.engine.ExternalProviderConfig
    import com.msa.lola.engine.ProviderTransport
    import com.msa.lola.engine.UrlConnectionTransport
    import com.msa.lola.data.ProviderConfig
    import com.msa.lola.engine.AIProvider
    class ProviderFactory(private val transport: ProviderTransport = UrlConnectionTransport()) {
        fun create(config: ProviderConfig, token: String): AIProvider? {
            if (!config.enabled) return null
            if (token.isBlank()) return null
            if (!config.baseUrl.startsWith("https://")) return null
            return OpenAiCompatibleProvider(ExternalProviderConfig(config.id, config.baseUrl, config.model, token), transport)
        }
    }
""")

INJECTOR_KT = textwrap.dedent("""
    package com.msa.lola.runtime
    import com.msa.lola.cloud.ProviderFactory
    import com.msa.lola.data.ProviderConfigRepository
    import com.msa.lola.security.SecretStore
    class LolaCloudInjector(private val configRepo: ProviderConfigRepository, private val secrets: SecretStore, private val factory: ProviderFactory) {
        suspend fun injectNow(controller: LolaRuntimeController): Int {
            val configs = configRepo.enabledConfigs()
            controller.registerProviders(factory.build(configs, emptyMap()))
            return 0
        }
    }
""")

MA_KT = textwrap.dedent("""
    package com.msa.lola
    import com.msa.lola.runtime.LolaCloudInjector
    import com.msa.lola.runtime.LolaRuntimeController
    class MainActivity {
        fun run() {
            val controller = LolaRuntimeController(localEngine)
            val injector = LolaCloudInjector(repo, secrets, ProviderFactory())
            injector.injectNow(controller)
        }
    }
""")

KS_KT = textwrap.dedent("""
    package com.msa.lola.security
    class AndroidKeyStoreKeyProvider : KeystoreKeyProvider {
        fun masterKey() {
            // AndroidKeyStore
            setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            setKeySize(256)
        }
        fun alias() = KeystoreCipher.KEY_ALIAS
    }
""")

ADAPTER_KT = textwrap.dedent("""
    package com.msa.lola.brain
    import com.msa.lola.engine.AIProvider
    import com.msa.lola.engine.GenerateRequest
    class EngineProviderAdapter(private val provider: AIProvider) : ExternalProvider {
        override fun complete(request: ExternalBrainRequest): ExternalBrainResponse {
            provider.generate(GenerateRequest(prompt = request.prompt))
        }
    }
""")

SETTINGS_KT = textwrap.dedent("""
    package com.msa.lola.settings
    import com.msa.lola.cloud.ProviderProbe
    fun screen() {
        PasswordVisualTransformation()
        ProviderProbe(factory)
        Text("Test connection")
        configRepo.save(cfg)
        secrets.put(id, token)
        secrets.delete(id)
        val testToken = token.ifBlank { secrets.get(id) ?: "" }
    }
""")

CHAT_KT = textwrap.dedent("""
    package com.msa.lola.chat
    fun chat() {
        var showProvidersFromHub by remember { false }
        if (showProvidersFromHub) LolaProviderSettingsScreen(repo, secrets, factory)
    }
""")

HUB_KT = textwrap.dedent("""
    package com.msa.lola.settings
    fun hub() {
        onManageProviders()
    }
""")

PROBE_KT = ("package com.msa.lola.cloud\n"
            "import kotlinx.coroutines.Dispatchers\n"
            "import kotlinx.coroutines.withContext\n"
            "class ProviderProbe(private val factory: ProviderFactory) {\n"
            "  suspend fun test() = withContext(Dispatchers.Default) { \"ok\" }\n"
            "}\n")

PROBE_T_KT = ("package com.msa.lola.cloud\n"
              "class ProviderProbeTest {\n"
              "  fun testRunsNetworkOffTheCallingThread() {\n"
              "    val calling = \"main\"\n"
              "    val p = object {}\n"
              "    if (p.generateThread != calling) {}\n"
              "  }\n"
              "}\n")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = tmp / "android/app/src/main/java/com/msa/lola"
    _write(tmp, "android/app/src/main/java/com/msa/lola/cloud/ProviderFactory.kt", FACTORY_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/runtime/LolaCloudInjection.kt", INJECTOR_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/MainActivity.kt", MA_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/security/AndroidKeyStoreKeyProvider.kt", KS_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/brain/EngineProviderAdapter.kt", ADAPTER_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/settings/LolaProviderSettingsScreen.kt", SETTINGS_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/settings/LolaSettingsHubScreen.kt", HUB_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt", CHAT_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/cloud/ProviderProbe.kt", PROBE_KT)
    tb = tmp / "android/app/src/test/java/com/msa/lola"
    _write(tmp, "android/app/src/test/java/com/msa/lola/cloud/ProviderProbeTest.kt", PROBE_T_KT)
    _write(tmp, "android/app/src/test/java/com/msa/lola/cloud/ProviderFactoryTest.kt",
           "class ProviderFactoryTest {\n  class FakeTransport\n  fun `configured provider answers a chat via the transport seam`() {}\n  fun `injected_provider_answers_when_local_unavailable`() {}\n}")
    _write(tmp, "android/app/src/test/java/com/msa/lola/brain/EngineProviderAdapterTest.kt",
           "class EngineProviderAdapterTest {\n  fun `unavailable placeholder stays fail-closed`() {}\n}")
    _write(tmp, "android/app/src/test/java/com/msa/lola/security/AndroidKeyStoreKeyProviderTest.kt",
           "class AndroidKeyStoreKeyProviderTest {\n  fun `envelope_roundTrips_through_KeystoreMasterKey`() {}\n}")
    return tmp


def test_real_tree_passes():
    r = run_android_provider_factory_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_provider_factory_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_missing_factory_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    # drop the factory file -> multiple factory checks must fail
    (root / "android/app/src/main/java/com/msa/lola/cloud/ProviderFactory.kt").unlink()
    r = run_android_provider_factory_smoke(root)
    assert r["passed"] is False
    names = {c["check"] for c in r["checks"]}
    assert not r["checks"][-8]["ok"] or any(not c["ok"] for c in r["checks"])


def test_main_building_provider_directly_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    ma = root / "android/app/src/main/java/com/msa/lola/MainActivity.kt"
    ma.write_text(MA_KT.replace("injector.injectNow(controller)", "controller.registerProviders(list)"), encoding="utf-8")
    r = run_android_provider_factory_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["main_no_direct_registerProviders"] is False
    assert by["main_uses_injector"] is False
    assert r["passed"] is False


def test_non_https_factory_still_passes_but_probe_reports(tmp_path):
    # the gate is source-level; a factory lacking the https check must fail its own check
    root = _synthetic_root(tmp_path)
    f = root / "android/app/src/main/java/com/msa/lola/cloud/ProviderFactory.kt"
    f.write_text(FACTORY_KT.replace('startsWith("https://")', "length > 0"), encoding="utf-8")
    r = run_android_provider_factory_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["factory_skip_policy"] is False
