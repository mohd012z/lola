#!/usr/bin/env python3
"""P45 — Android lifecycle + cancellation hardening gate (thread P19E / §6 §9).

Source-level, stdlib-only, zero model calls. Proves the request-lifecycle invariants
the architecture defers to P19E and that P40-P44 left as a skeleton:
  - a Cancellation token per request (plain JVM, no Android)
  - the transport aborts the live connection on cancel (Stop reaches the socket)
  - the router propagates Cancelled (a Stop is not a provider to fail over)
  - the controller owns stopCurrent()/cancelAll(); session outcome CANCELLED
  - model switch cancels the superseded session (AndroidModelLoader callback)
  - the UI has a Stop button + cancels all on screen dispose (no stale state)
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(base: Path, *parts) -> str:
    p = base.joinpath(*parts)
    return p.read_text(encoding="utf-8") if p.exists() else ""


def run_android_lifecycle_cancellation_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    src = base / "android/app/src"
    checks = []
    tok = _read(src, "main/java/com/msa/lola/engine/Cancellation.kt")
    eng = _read(src, "main/java/com/msa/lola/engine/OpenAiCompatibleProvider.kt")
    ggg = _read(src, "main/java/com/msa/lola/engine/GgufLocalEngine.kt")
    rtr = _read(src, "main/java/com/msa/lola/engine/IntelligenceRouter.kt")
    ctl = _read(src, "main/java/com/msa/lola/runtime/LolaRuntimeController.kt")
    ldr = _read(src, "main/java/com/msa/lola/model/AndroidModelLoader.kt")
    brg = _read(src, "main/java/com/msa/lola/chat/LolaChatBridge.kt")
    scr = _read(src, "main/java/com/msa/lola/chat/LolaLiveChatScreen.kt")
    tst = _read(src, "test/java/com/msa/lola/runtime/LolaLifecycleCancellationTest.kt")

    # 1. the token
    checks.append(("cancellation_token_present", "class Cancellation" in tok and "fun cancel()" in tok))
    checks.append(("token_onDone_callback", "fun onDone(" in tok))
    checks.append(("token_no_android", "android." not in tok))
    # 2. transport aborts on cancel
    checks.append(("transport_token_bearing", "fun post(url: String, headers: Map<String, String>, body: String, cancellation: Cancellation" in eng))
    checks.append(("transport_default_for_compat", "cancellation: Cancellation = Cancellation.NONE" in eng))
    checks.append(("transport_aborts_connection", "connection.abort()" in eng))
    # 3. provider maps cancel to a typed failure
    checks.append(("provider_cancelled_typed", "is CancellationException -> Cancelled(" in eng))
    # 4. local engine takes the token
    checks.append(("local_engine_token", "generate(request: GenerateRequest, cancellation: Cancellation)" in ggg))
    # 5. router threads + propagates
    checks.append(("router_token_param", "generate(request: GenerateRequest, mode: RoutingMode, cancellation: Cancellation" in rtr))
    checks.append(("router_passes_token", ".generate(request, cancellation)" in rtr))
    checks.append(("router_propagates_cancel", "catch (e: Cancelled)" in rtr))
    # 6. controller owns stop
    checks.append(("controller_stop_current", "fun stopCurrent(): Boolean" in ctl))
    checks.append(("controller_cancel_all", "fun cancelAll()" in ctl))
    checks.append(("controller_active_session_var", "var activeSession: InferenceSession?" in ctl))
    checks.append(("controller_cancelled_outcome", '"CANCELLED"' in ctl))
    checks.append(("controller_token_per_request", re.search(r"val token = Cancellation\(\)", ctl) is not None))
    # 7. model switch
    checks.append(("loader_model_switch_hook", "onModelSwitch: () -> Unit" in ldr and "onModelSwitch()" in ldr))
    # 8. bridge + UI
    checks.append(("bridge_stop", "fun stopCurrent()" in brg))
    checks.append(("bridge_cancel_all", "fun cancelAll()" in brg))
    checks.append(("ui_stop_button", '"Stop"' in scr))
    checks.append(("ui_dispose_cancel", "DisposableEffect" in scr and "cancelAll()" in scr))
    checks.append(("ui_stale_safe_guard", "stopRequested" in scr))
    # 9. the falsification tests exist
    for t in [
        "stop_mid_generation_aborts_transport",
        "cancel_all_clears_active_session",
        "model_switch_cancels_previous_session",
    ]:
        checks.append(("test_" + t, t in tst))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_lifecycle_cancellation",
        "phase": "P45 (thread P19E)",
        "architecture": "docs/superpowers/specs/android-cloud-provider-injection-v1.md",
        "model_calls": 0,
        "checks_total": len(checks),
        "checks_passed": sum(1 for _, ok in checks if ok),
        "passed": passed,
        "checks": [{"check": n, "ok": bool(ok)} for n, ok in checks],
    }


if __name__ == "__main__":
    result = run_android_lifecycle_cancellation_smoke(Path(sys.argv[1]) if len(sys.argv) > 1 else None)
    print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
    sys.exit(0 if result["passed"] else 1)
