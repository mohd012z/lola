"""P45 — Android lifecycle + cancellation hardening gate tests (thread P19E / §6 §9).

Source-level gate: the cancellation BEHAVIOR is proven by the JVM tests in the
Android APK job (LolaLifecycleCancellationTest); these Python tests prove the gate
itself — passes on the real tree, passes on a complete synthetic tree, fails when a
required piece is missing (no token / no transport abort / no Stop wiring / no tests),
and makes 0 model calls.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

import sys
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from lola_android_lifecycle_cancellation import run_android_lifecycle_cancellation_smoke

REAL = Path(__file__).resolve().parent.parent


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(textwrap.dedent(content).strip() + "\n", encoding="utf-8")


TOKEN = """
    package com.msa.lola.engine
    class Cancellation {
        @Volatile var cancelled: Boolean = false; private set
        fun cancel() {}
        fun onDone(action: () -> Unit) {}
    }
"""

ENGINE = """
    package com.msa.lola.engine
    interface ProviderTransport {
        fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
        fun post4(url: String, headers: Map<String, String>, body: String, cancellation: Cancellation): HttpResponse = post(url, headers, body)
    }
    class UrlConnectionTransport : ProviderTransport {
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse =
            post4(url, headers, body, Cancellation.NONE)
        override fun post4(url: String, headers: Map<String, String>, body: String, cancellation: Cancellation): HttpResponse {
            val connection = URL(url).openConnection() as HttpURLConnection
            cancellation.onDone { runCatching { connection.disconnect() } }
            connection.disconnect()
            return HttpResponse(200, "")
        }
    }
    class OpenAiCompatibleProvider : AIProvider {
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            try {
                transport.post4("u", mapOf(), "b", cancellation)
            } catch (e: Throwable) {
                val failure = when (e) {
                    is CancellationException -> Cancelled("x")
                    else -> ServerFailure("x")
                }
                throw failure
            }
            return GenerateResult("x", id, false)
        }
    }
"""

GGUF = """
    package com.msa.lola.engine
    class GgufLocalEngine : LocalEngine {
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            if (cancellation.cancelled) throw Cancelled("cancelled")
            return GenerateResult("x", id, true)
        }
    }
"""

ROUTER = """
    package com.msa.lola.engine
    class IntelligenceRouter(private val local: LocalEngine) {
        suspend fun generate(request: GenerateRequest, mode: RoutingMode, cancellation: Cancellation = Cancellation.NONE): GenerateResult {
            val first = local.generate(request, cancellation)
            for (c in candidates) {
                try { return c.generate(request, cancellation) }
                catch (e: Cancelled) { throw e }
            }
            return first
        }
    }
"""

CONTROLLER = """
    package com.msa.lola.runtime
    class LolaRuntimeController(private val local: LocalEngine) {
        var activeSession: InferenceSession? = null; private set
        private var activeToken: Cancellation? = null
        fun stopCurrent(): Boolean { val t = activeToken ?: return false; t.cancel(); return true }
        fun cancelAll() { activeToken?.cancel() }
        suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): RuntimeAnswer {
            val token = Cancellation()
            val session = InferenceSession("id", mode, 0L)
            var outcome = "FAILED"
            try { router.generate(GenerateRequest(prompt), mode, token); outcome = "DONE" }
            catch (e: Cancelled) { outcome = "CANCELLED"; throw e }
            return RuntimeAnswer(session, GenerateResult("x", "p", false))
        }
        private val router = IntelligenceRouter(local)
    }
"""

LOADER = """
    package com.msa.lola.model
    class AndroidModelLoader(context: Context, private val engine: GgufLocalEngine, private val onModelSwitch: () -> Unit = {}) {
        suspend fun importAndLoad(uri: Uri): ProviderHealth { onModelSwitch(); return ProviderHealth(true, "x") }
    }
"""

BRIDGE = """
    package com.msa.lola.chat
    class LolaChatBridge(private val controller: LolaRuntimeController) {
        fun stopCurrent(): Boolean = controller.stopCurrent()
        fun cancelAll() = controller.cancelAll()
    }
"""

SCREEN = """
    package com.msa.lola.chat
    @Composable fun LolaLiveChatScreen(bridge: LolaChatBridge) {
        var stopRequested by remember { mutableStateOf(false) }
        DisposableEffect(Unit) { onDispose { bridge.cancelAll() } }
        if (loading) Button(onClick = { stopRequested = true }) { Text("Stop") }
    }
"""

TESTS = """
    package com.msa.lola.runtime
    class LolaLifecycleCancellationTest {
        @Test fun stop_mid_generation_aborts_transport() = runTest { }
        @Test fun cancel_all_clears_active_session() = runTest { }
        @Test fun model_switch_cancels_previous_session() { }
    }
"""


def _synthetic_root(tmp: Path) -> Path:
    m = tmp / "android/app/src/main/java/com/msa/lola"
    _write(tmp, str(m.relative_to(tmp) / "engine/Cancellation.kt"), TOKEN)
    _write(tmp, str(m.relative_to(tmp) / "engine/OpenAiCompatibleProvider.kt"), ENGINE)
    _write(tmp, str(m.relative_to(tmp) / "engine/GgufLocalEngine.kt"), GGUF)
    _write(tmp, str(m.relative_to(tmp) / "engine/IntelligenceRouter.kt"), ROUTER)
    _write(tmp, str(m.relative_to(tmp) / "runtime/LolaRuntimeController.kt"), CONTROLLER)
    _write(tmp, str(m.relative_to(tmp) / "model/AndroidModelLoader.kt"), LOADER)
    _write(tmp, str(m.relative_to(tmp) / "chat/LolaChatBridge.kt"), BRIDGE)
    _write(tmp, str(m.relative_to(tmp) / "chat/LolaLiveChatScreen.kt"), SCREEN)
    t = tmp / "android/app/src/test/java/com/msa/lola"
    _write(tmp, str(t.relative_to(tmp) / "runtime/LolaLifecycleCancellationTest.kt"), TESTS)
    return tmp


def test_real_tree_passes():
    r = run_android_lifecycle_cancellation_smoke(REAL)
    assert r["passed"], [c["check"] for c in r["checks"] if not c["ok"]]
    assert r["model_calls"] == 0


def test_synthetic_tree_passes(tmp_path):
    root = _synthetic_root(tmp_path)
    r = run_android_lifecycle_cancellation_smoke(root)
    assert r["passed"], [c["check"] for c in r["checks"] if not c["ok"]]


def test_no_token_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/Cancellation.kt"
    p.write_text(p.read_text().replace("class Cancellation {", "class Token {").replace("fun cancel()", "fun stop()"), encoding="utf-8")
    r = run_android_lifecycle_cancellation_smoke(root)
    assert not r["passed"]
    assert any(c["check"] == "cancellation_token_present" and not c["ok"] for c in r["checks"])


def test_no_transport_abort_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt"
    # remove the cancellation-aware teardown (the onDone hook) — the gate must fail
    s = p.read_text()
    s = s.replace("cancellation.onDone { runCatching { connection.disconnect() } }\n", "")
    p.write_text(s, encoding="utf-8")
    r = run_android_lifecycle_cancellation_smoke(root)
    assert not r["passed"]
    assert any(c["check"] == "transport_aborts_connection" and not c["ok"] for c in r["checks"])


def test_no_stop_ui_fails(tmp_path):
    root = _synthetic_root(tmp_path)
    p = root / "android/app/src/main/java/com/msa/lola/chat/LolaLiveChatScreen.kt"
    s = p.read_text().replace('"Stop"', '"Send"').replace("stopRequested", "unused").replace("DisposableEffect", "LaunchedEffect")
    p.write_text(s, encoding="utf-8")
    r = run_android_lifecycle_cancellation_smoke(root)
    assert not r["passed"]
    for c in r["checks"]:
        if c["check"] in ("ui_stop_button", "ui_dispose_cancel", "ui_stale_safe_guard"):
            assert not c["ok"]


def test_zero_model_calls(tmp_path):
    r = run_android_lifecycle_cancellation_smoke(REAL)
    assert r["model_calls"] == 0
