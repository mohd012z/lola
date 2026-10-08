#!/usr/bin/env python3
"""P45 RED probe — Android lifecycle + cancellation hardening (thread P19E / §6 §9).

Before P45: no Stop button, a request in flight could not be cancelled (synchronous
HttpURLConnection with no lifecycle ownership), a model switch could not cancel the
generation it supersedes, and screen-close could not cancel an in-flight session.
After P45: a Cancellation token per request propagates to the transport (connection
abort), the controller owns stopCurrent()/cancelAll(), the session outcome is
CANCELLED, and a response arriving after stop updates nothing (stale-safe).
"""
import sys
from pathlib import Path

root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = root / "android/app/src/main/java/com/msa/lola"
T = root / "android/app/src/test/java/com/msa/lola"
gaps = []


def rd(p):
    return p.read_text(encoding="utf-8") if p.exists() else ""


# 1. Cancellation token — plain, no Android
tok = M / "engine/Cancellation.kt"
s = rd(tok)
if not tok.exists():
    gaps.append("engine/Cancellation.kt absent (the P45 cancellation token)")
else:
    for n in ["class Cancellation", "var cancelled", "fun cancel()", "fun onDone("]:
        if n not in s:
            gaps.append(f"Cancellation: missing {n!r}")
    if "android." in s:
        gaps.append("Cancellation must be plain JVM (no android. imports)")

# 2. transport gets a token; the real one aborts
eng = M / "engine/OpenAiCompatibleProvider.kt"
s = rd(eng)
if not eng.exists():
    gaps.append("OpenAiCompatibleProvider.kt absent")
else:
    if "fun post(url: String, headers: Map<String, String>, body: String, cancellation: Cancellation" not in s:
        gaps.append("ProviderTransport lacks the token-bearing post(url, headers, body, Cancellation)")
    if "Cancellation.NONE" not in s.split("fun interface ProviderTransport")[1][:400]:
        gaps.append("ProviderTransport must keep a default token (existing fakes still compile)")
    if "cancellation.onDone" not in s or "connection.abort()" not in s:
        gaps.append("UrlConnectionTransport must abort the live connection on cancel")
    if "generate(request: GenerateRequest, cancellation: Cancellation" not in s:
        gaps.append("OpenAiCompatibleProvider.generate must take a Cancellation token")
    if "Cancelled(" not in s:
        gaps.append("OpenAiCompatibleProvider must throw the typed Cancelled failure")

# 3. local engine token
g = M / "engine/GgufLocalEngine.kt"
s = rd(g)
if not g.exists():
    gaps.append("GgufLocalEngine.kt absent")
elif "generate(request: GenerateRequest, cancellation: Cancellation" not in s:
    gaps.append("GgufLocalEngine.generate must take a Cancellation token")

# 4. router threads the token
r = M / "engine/IntelligenceRouter.kt"
s = rd(r)
if not r.exists():
    gaps.append("IntelligenceRouter.kt absent")
else:
    if "generate(request: GenerateRequest, mode: RoutingMode, cancellation: Cancellation" not in s:
        gaps.append("IntelligenceRouter.generate must take a Cancellation token")
    if ".generate(request, cancellation)" not in s:
        gaps.append("IntelligenceRouter must pass the token to the providers")

# 5. controller owns stop + active session
c = M / "runtime/LolaRuntimeController.kt"
s = rd(c)
if not c.exists():
    gaps.append("LolaRuntimeController.kt absent")
else:
    for n in ["fun stopCurrent()", "fun cancelAll()", "var activeSession", "CANCELLED"]:
        if n not in s:
            gaps.append(f"controller: missing {n!r}")
    if "Cancellation()" not in s:
        gaps.append("controller must create a Cancellation per request")

# 6. loader cancels the session it supersedes
l = M / "model/AndroidModelLoader.kt"
s = rd(l)
if not l.exists():
    gaps.append("AndroidModelLoader.kt absent")
elif "onModelSwitch()" not in s:
    gaps.append("AndroidModelLoader.importAndLoad must fire the model-switch hook (cancels the active session)")

# 7. UI: Stop + screen-close + bridge
b = M / "chat/LolaChatBridge.kt"
s = rd(b)
if not b.exists():
    gaps.append("LolaChatBridge.kt absent")
else:
    if "fun stopCurrent()" not in s:
        gaps.append("LolaChatBridge must expose stopCurrent()")
    if "Stopped" not in s:
        gaps.append("LolaChatBridge must surface a Stopped state")
sc = M / "chat/LolaLiveChatScreen.kt"
s = rd(sc)
if not sc.exists():
    gaps.append("LolaLiveChatScreen.kt absent")
else:
    if '"Stop"' not in s:
        gaps.append("chat screen must have a Stop button while generating")
    if "cancelAll()" not in s:
        gaps.append("chat screen must cancelAll on dispose (screen-close/rotation)")

# 8. the falsification tests exist
ft = T / "runtime/LolaLifecycleCancellationTest.kt"
s = rd(ft)
if not ft.exists():
    gaps.append("runtime/LolaLifecycleCancellationTest.kt absent")
else:
    for t in [
        "stop_mid_generation_aborts_transport",
        "stop_current_marks_session_cancelled_and_is_stale_safe",
        "cancel_all_clears_active_session",
        "model_switch_cancels_previous_session",
    ]:
        if t not in s:
            gaps.append(f"test file: missing {t!r}")

if gaps:
    print("RED — gaps for P45 (lifecycle + cancellation):")
    for g in gaps:
        print(" - " + g)
    sys.exit(1)
print("GREEN — P45 lifecycle + cancellation wired (architecture §6/§9)")
sys.exit(0)
