"""P49 adaptive free-tier routing gate tests.

Source-level gate (no local Android SDK): proves the GATE itself — passes on
the real tree, passes on a synthetic tree carrying every pinned marker, and
FAILS on the variants that describe the pre-P49 weakness (static ordering,
no cooldown skip, no quota gate, no preset table). 0 model calls.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_adaptive_free_tier import run_android_adaptive_free_tier_smoke

REAL = Path(__file__).resolve().parent.parent

PENALTY_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class AdaptivePenalty {
        companion object {
            const val PENALTY_RATE_LIMITED = 10
            const val PENALTY_TRANSIENT = 3
            const val PENALTY_CAP = 100
            const val COOLDOWN_MS = 90_000L
            const val DECAY_STEP_MS = 60_000L
        }
        fun onRateLimited(now: Long = System.currentTimeMillis()) {}
        fun onTransient(now: Long = System.currentTimeMillis()) {}
        fun onSuccess() {}
        fun inCooldown(now: Long = System.currentTimeMillis()): Boolean = false
        fun decay(elapsedMs: Long, now: Long): Int = 0
    }
""")

QUOTA_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class QuotaGuard(
        val rpm: Int = 30,
        val tpm: Int = 200_000,
        val rpd: Int = 2_000,
        val tpd: Long = 5_000_000L,
    ) {
        companion object {
            const val MINUTE_MS = 60_000L
            const val DAY_MS = 86_400_000L
            const val CHARS_PER_TOKEN = 4
            fun estimateTokens(text: String): Int = 1
            fun defaults(): QuotaGuard = QuotaGuard()
        }
        fun tryAcquire(estimatedTokens: Int, now: Long = System.currentTimeMillis()): Boolean = true
    }
""")

ROUTER_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class IntelligenceRouter(
        private val local: LocalEngine,
        private val external: List<AIProvider> = emptyList(),
    ) {
        companion object {
            private val penaltyRegistry = HashMap<String, AdaptivePenalty>()
            private val quotaRegistry = HashMap<String, QuotaGuard>()
            fun resetPenalties() {}
            fun penaltyFor(id: String): AdaptivePenalty = AdaptivePenalty()
            fun noteQuota(id: String, guard: QuotaGuard): QuotaGuard = guard
            fun quotaFor(id: String): QuotaGuard? = null
            fun forget(id: String) {}
        }
        fun pickExternal(): List<AIProvider> =
            external.mapIndexed { i, p -> i to p }.filter { (_, p) ->
                val st = (p as? OpenAiCompatibleProvider)?.state ?: ProviderState.READY
                st.isWorthAttempting
            }
                .filter { (_, p) -> !penaltyFor(p.id).inCooldown() }
                .sortedWith(compareBy({ penaltyFor(it.second.id).value }, { it.first }))
                .map { it.second }
        private fun recordFailure(providerId: String, kind: FailureKind) {
            val p = penaltyFor(providerId)
            when (kind) {
                FailureKind.RateLimited -> p.onRateLimited()
                FailureKind.Timeout, FailureKind.ServerFailure,
                FailureKind.NetworkUnavailable -> p.onTransient()
                else -> Unit
            }
        }
        suspend fun generate(request: GenerateRequest, mode: RoutingMode): GenerateResult {
            if (mode == RoutingMode.LOCAL_ONLY) {
                throw NoProviderAvailable("Local engine unavailable (LOCAL_ONLY; no cloud fallback)")
            }
            for (c in pickExternal()) {
                val est = QuotaGuard.estimateTokens(request.prompt)
                val guard = quotaFor(c.id)
                if (guard != null && !guard.tryAcquire(est)) {
                    penaltyFor(c.id).onRateLimited()
                    continue
                }
                try {
                    val result = c.generate(request, Cancellation.NONE)
                    penaltyFor(c.id).onSuccess()
                    return result
                } catch (e: Cancelled) {
                    throw e
                } catch (e: ProviderFailure) {
                    recordFailure(c.id, e.kind)
                } catch (e: Throwable) {
                    val failure = classifyProviderFailure(e)
                    recordFailure(c.id, failure.kind)
                }
            }
            throw NoProviderAvailable("No AI provider could answer")
        }
    }
""")

PRESETS_KT = textwrap.dedent("""\
    package com.msa.lola.cloud
    data class FreeLlmPreset(
        val id: String, val label: String, val baseUrl: String, val model: String,
        val rpm: Int, val tpm: Int, val keyUrl: String, val note: String,
    )
    object FreeLlmPresets {
        val MINDA = FreeLlmPreset(
            id = MindaProviderDefaults.ID,
            label = "Minda (team)",
            baseUrl = MindaProviderDefaults.BASE_URL,
            model = MindaProviderDefaults.MODEL,
            rpm = 60, tpm = 1_000_000, keyUrl = "", note = "",
        )
        val GROQ = FreeLlmPreset(
            id = "groq", label = "Groq (free)",
            baseUrl = "https://api.groq.com/openai/v1", model = "groq/compound",
            rpm = 14, tpm = 12_000, keyUrl = "https://console.groq.com/keys", note = "",
        )
        val CEREBRAS = FreeLlmPreset(
            id = "cerebras", label = "Cerebras (free)",
            baseUrl = "https://api.cerebras.ai/v1", model = "llama3.1-70b",
            rpm = 25, tpm = 100_000, keyUrl = "https://cloud.cerebras.ai/", note = "",
        )
        val MISTRAL = FreeLlmPreset(
            id = "mistral", label = "Mistral (free)",
            baseUrl = "https://api.mistral.ai/v1", model = "mistral-small-latest",
            rpm = 10, tpm = 150_000, keyUrl = "https://console.mistral.ai/api-keys", note = "",
        )
        val OPENROUTER = FreeLlmPreset(
            id = "openrouter", label = "OpenRouter (free)",
            baseUrl = "https://openrouter.ai/api/v1",
            model = "nvidia/nemotron-3-ultra-550b-a55b:free",
            rpm = 20, tpm = 100_000, keyUrl = "https://openrouter.ai/settings/keys", note = "",
        )
        val NVIDIA_NIM = FreeLlmPreset(
            id = "nvidia_nim", label = "NVIDIA NIM (free)",
            baseUrl = "https://integrate.api.nvidia.com/v1", model = "z-ai/glm-5.2",
            rpm = 30, tpm = 200_000, keyUrl = "https://build.nvidia.com/settings/api-keys", note = "",
        )
        val ALL: List<FreeLlmPreset> = listOf(MINDA, GROQ, CEREBRAS, MISTRAL, OPENROUTER, NVIDIA_NIM)
        fun quotaFor(id: String): Pair<Int, Int>? =
            ALL.firstOrNull { it.id == id }?.let { it.rpm to it.tpm }
    }
""")

MINDA_KT = textwrap.dedent("""\
    package com.msa.lola.cloud
    object MindaProviderDefaults {
        const val ID: String = "minda"
        const val BASE_URL: String = "https://minda.cyberaman.my/v1"
        const val MODEL: String = "llm_model_fp8"
    }
""")

CONTROLLER_KT = textwrap.dedent("""\
    package com.msa.lola.runtime
    import com.msa.lola.cloud.FreeLlmPresets
    import com.msa.lola.engine.IntelligenceRouter
    import com.msa.lola.engine.QuotaGuard
    class LolaRuntimeController(localEngine: LocalEngine) {
        private val local: LocalEngine = localEngine
        private var external: List<AIProvider> = emptyList()
        private val router: IntelligenceRouter
            get() = IntelligenceRouter(local, external)
        fun registerProviders(providers: List<AIProvider>) {
            val kept = providers.filter { it.id.isNotBlank() }
            external.forEach { p ->
                if (p.id !in kept.map { it.id }) IntelligenceRouter.forget(p.id)
            }
            kept.forEach { p ->
                val quota = FreeLlmPresets.quotaFor(p.id)?.let { (rpm, tpm) ->
                    QuotaGuard(rpm = rpm, tpm = tpm)
                }
                if (quota != null) IntelligenceRouter.noteQuota(p.id, quota)
            }
            external = kept
        }
    }
""")

SETTINGS_KT = textwrap.dedent("""\
    package com.msa.lola.settings
    import com.msa.lola.cloud.FreeLlmPresets
    import com.msa.lola.cloud.MindaProviderDefaults
    fun screen() {
        var id by remember { mutableStateOf(MindaProviderDefaults.ID) }
        FreeLlmPresets.ALL.forEach { preset ->
            chip(preset) {
                id = preset.id
                baseUrl = preset.baseUrl
                model = preset.model
            }
        }
    }
""")

POLICY_TEST_KT = textwrap.dedent("""\
    package com.msa.lola.engine
    class AdaptiveRoutingPolicyTest {
        @Before fun setUp() { IntelligenceRouter.resetPenalties() }
        @Test fun penaltyIncreasesOnRateLimitAndDecreasesOnSuccess() {}
        @Test fun routerSkipsProviderInCooldown() {}
        @Test fun routerQuotaGuardRejectsBeforeNetwork() {}
    }
""")

PRESETS_TEST_KT = textwrap.dedent("""\
    package com.msa.lola.cloud
    class FreeLlmPresetsTest {
        @Test fun knownFreeEndpointsArePinned() {}
        @Test fun quotaForResolvesEveryNonMindaPreset() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    base = "android/app/src/main/java/com/msa/lola"
    _write(tmp, f"{base}/engine/AdaptivePenalty.kt", PENALTY_KT)
    _write(tmp, f"{base}/engine/QuotaGuard.kt", QUOTA_KT)
    _write(tmp, f"{base}/engine/IntelligenceRouter.kt", ROUTER_KT)
    _write(tmp, f"{base}/cloud/MindaProviderDefaults.kt", MINDA_KT)
    _write(tmp, f"{base}/cloud/FreeLlmPresets.kt", PRESETS_KT)
    _write(tmp, f"{base}/runtime/LolaRuntimeController.kt", CONTROLLER_KT)
    _write(tmp, f"{base}/settings/LolaProviderSettingsScreen.kt", SETTINGS_KT)
    _write(tmp, "android/app/src/test/java/com/msa/lola/engine/AdaptiveRoutingPolicyTest.kt", POLICY_TEST_KT)
    _write(tmp, "android/app/src/test/java/com/msa/lola/cloud/FreeLlmPresetsTest.kt", PRESETS_TEST_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_adaptive_free_tier_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    r = run_android_adaptive_free_tier_smoke(_synthetic_root(tmp_path))
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"


def test_static_ordering_fails(tmp_path):
    """Pre-P49 shape: pickExternal with NO penalty sort + NO cooldown skip."""
    root = _synthetic_root(tmp_path)
    router = root / "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt"
    router.write_text(
        ROUTER_KT.replace(
            """.filter { (_, p) -> !penaltyFor(p.id).inCooldown() }
            .sortedWith(compareBy({ penaltyFor(it.second.id).value }, { it.first }))
            .map { it.second }""",
            """.map { it.second }""",
        ),
        encoding="utf-8",
    )
    r = run_android_adaptive_free_tier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["router_adaptive_ordering"] is False
    assert r["passed"] is False


def test_no_quota_gate_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    router = root / "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt"
    text = router.read_text(encoding="utf-8").replace(
        "guard.tryAcquire(est)", "guard.tryAcquire(0)"
    ).replace("QuotaGuard.estimateTokens", "QuotaGuard.estimate")
    router.write_text(text, encoding="utf-8")
    r = run_android_adaptive_free_tier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["router_quota_gate"] is False
    assert r["passed"] is False


def test_missing_presets_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    (root / "android/app/src/main/java/com/msa/lola/cloud/FreeLlmPresets.kt").unlink()
    r = run_android_adaptive_free_tier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["presets_file_present"] is False
    assert by["presets_object"] is False
    assert by["presets_catalog_urls"] is False
    assert r["passed"] is False


def test_paid_default_model_fails(tmp_path):
    """A non-:free OpenRouter model would bill — the gate must catch it."""
    root = _synthetic_root(tmp_path)
    presets = root / "android/app/src/main/java/com/msa/lola/cloud/FreeLlmPresets.kt"
    presets.write_text(
        PRESETS_KT.replace("nvidia/nemotron-3-ultra-550b-a55b:free",
                           "nvidia/nemotron-3-ultra-550b-a55b"),
        encoding="utf-8",
    )
    r = run_android_adaptive_free_tier_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["presets_openrouter_free_suffix"] is False
    assert r["passed"] is False
