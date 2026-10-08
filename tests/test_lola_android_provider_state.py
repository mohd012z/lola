"""P43 — Android provider state machine + typed results gate tests (thread P19D).

Source-level gate: the state-machine BEHAVIOR (state transitions, typed results,
the privacy/lie falsifications) is proven by the JVM tests in the Android APK CI
job (no local Android SDK here). These Python tests prove the GATE itself: it
passes on the real tree, fails when a key invariant is missing (synthetic roots),
and makes 0 model calls.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_provider_state import run_android_provider_state_smoke

REAL = Path(__file__).resolve().parent.parent

STATE_KT = textwrap.dedent("""
    package com.msa.lola.engine
    enum class ProviderState {
        UNCONFIGURED, CONFIGURED, REACHABLE, AUTHENTICATED, READY, DISABLED,
        MISCONFIGURED, NETWORK_UNAVAILABLE, AUTH_FAILED, RATE_LIMITED, TIMEOUT, SERVER_ERROR;
        val isReady: Boolean get() = this == READY
        val isReachable: Boolean get() = this == REACHABLE || this == AUTHENTICATED || this == READY
        val isTerminalConfig: Boolean get() = this == UNCONFIGURED || this == DISABLED || this == MISCONFIGURED
        val isWorthAttempting: Boolean get() = this != UNCONFIGURED && this != DISABLED && this != MISCONFIGURED && this != AUTH_FAILED
    }
    sealed class FailureKind {
        data object AuthenticationFailure : FailureKind()
        data object RateLimited : FailureKind()
        data object Timeout : FailureKind()
        data object NetworkUnavailable : FailureKind()
        data object ServerFailure : FailureKind()
        data object InvalidResponse : FailureKind()
        data object Cancelled : FailureKind()
        data object NoProvider : FailureKind()
    }
    sealed class ProviderFailure(message: String, kind: FailureKind) : RuntimeException(message) { abstract val kind: FailureKind }
    fun nextStateFor(id: String, from: ProviderState, kind: FailureKind): ProviderState = when (kind) {
        FailureKind.AuthenticationFailure -> ProviderState.AUTH_FAILED
        FailureKind.RateLimited -> ProviderState.RATE_LIMITED
        FailureKind.InvalidResponse -> ProviderState.MISCONFIGURED
        else -> from
    }
    fun classifyProviderFailure(cause: Throwable): ProviderFailure = ProviderFailure("", FailureKind.NoProvider)
""")

PROVIDER_KT = textwrap.dedent("""
    package com.msa.lola.engine
    class OpenAiCompatibleProvider(private val config: ExternalProviderConfig, private val transport: ProviderTransport = UrlConnectionTransport()) : AIProvider {
        override val id = config.id
        override val isLocal = false
        @Volatile
        var state: ProviderState = ProviderState.CONFIGURED
            private set
        override suspend fun health() = ProviderHealth(state.isReady, "state")
        fun transition(kind: FailureKind) { state = nextStateFor(id, state, kind) }
        override suspend fun generate(request: GenerateRequest): GenerateResult {
            val response = try { transport.post("u", emptyMap(), "b") } catch (e: Throwable) {
                val failure = classifyProviderFailure(e); transition(failure.kind); throw failure
            }
            val failure: ProviderFailure? = when {
                response.code in 200..299 -> null
                response.code == 401 -> AuthenticationFailure("auth")
                response.code == 429 -> RateLimited("rate")
                else -> ServerFailure("server")
            }
            if (failure != null) { transition(failure.kind); throw failure }
            state = ProviderState.AUTHENTICATED
            state = ProviderState.READY
            return GenerateResult("x", id, false)
        }
    }
""")

ROUTER_KT = textwrap.dedent("""
    package com.msa.lola.engine
    class IntelligenceRouter(private val local: LocalEngine, private val external: List<AIProvider> = emptyList()) {
        private fun pickExternal(): List<AIProvider> = external.filter {
            val st = (it as? OpenAiCompatibleProvider)?.state ?: ProviderState.READY
            st.isWorthAttempting
        }
        suspend fun generate(request: GenerateRequest, mode: RoutingMode): GenerateResult {
            if (mode == RoutingMode.LOCAL_ONLY) {
                throw NoProviderAvailable("Local engine unavailable (LOCAL_ONLY; no cloud fallback)")
            }
            for (c in pickExternal()) {
                try { return c.generate(request) }
                catch (e: ProviderFailure) { /* next */ }
                catch (e: Throwable) { classifyProviderFailure(e) }
            }
            return GenerateResult("x", "none", true)
        }
    }
""")

CONTROLLER_KT = textwrap.dedent("""
    package com.msa.lola.runtime
    class LolaRuntimeController(private val local: LocalEngine) {
        fun registerProviders(providers: List<AIProvider>) {}
        suspend fun submit(prompt: String, mode: RoutingMode) {
            try {
                router().generate(GenerateRequest(prompt), mode)
            } catch (e: ProviderFailure) {
                val outcome = when (e.kind) { FailureKind.NoProvider -> "FAILED"; else -> "FAILED_${e.kind}" }
                throw e
            }
        }
    }
""")

FALS_KT = textwrap.dedent("""
    package com.msa.lola.engine
    class ProviderStateFalsificationTest {
        fun local_only_never_calls_external_when_local_ready() { assertEquals(0, t.posts) }
        fun configured_provider_is_not_ready_until_verified() { assertFalse(x) }
        fun timeout_surfaces_typed_failure_not_crash() {}
        fun auth_failed_sets_provider_state() {}
        fun rate_limited_sets_provider_state() {}
        fun auth_failed_provider_is_not_reattempted() {}
        fun no_provider_is_a_controlled_error_not_a_crash() {}
    }
""")


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def _synthetic_root(tmp: Path) -> Path:
    _write(tmp, "android/app/src/main/java/com/msa/lola/engine/ProviderState.kt", STATE_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt", PROVIDER_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt", ROUTER_KT)
    _write(tmp, "android/app/src/main/java/com/msa/lola/runtime/LolaRuntimeController.kt", CONTROLLER_KT)
    _write(tmp, "android/app/src/test/java/com/msa/lola/engine/ProviderStateFalsificationTest.kt", FALS_KT)
    return tmp


def test_real_tree_passes():
    r = run_android_provider_state_smoke(REAL)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {failed}"
    assert r["passed"] is True
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_provider_state_smoke(root)
    failed = [c["check"] for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {failed}"
    assert r["passed"] is True


def test_boolean_health_lie_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    s = p.read_text()
    s = s.replace("ProviderHealth(state.isReady, \"state\")", "ProviderHealth(true, \"configured\")")
    s = s.replace("var state: ProviderState = ProviderState.CONFIGURED", "val state: ProviderState = ProviderState.READY")
    p.write_text(s, encoding="utf-8")
    r = run_android_provider_state_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["provider_honest_health"] is False
    assert by["provider_starts_configured"] is False
    assert r["passed"] is False


def test_raw_check_crash_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    s = p.read_text()
    s = s.replace("val response = try {", "check(response.code in 200..299)\n            val response = try {")
    p.write_text(s, encoding="utf-8")
    r = run_android_provider_state_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["provider_no_raw_check_crash"] is False
    assert r["passed"] is False


def test_router_without_privacy_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/IntelligenceRouter.kt"
    s = p.read_text()
    s = s.replace("Local engine unavailable (LOCAL_ONLY; no cloud fallback)", "Local unavailable")
    p.write_text(s, encoding="utf-8")
    r = run_android_provider_state_smoke(root)
    by = {c["check"]: c["ok"] for c in r["checks"]}
    assert by["router_local_only_privacy"] is False
    assert r["passed"] is False
