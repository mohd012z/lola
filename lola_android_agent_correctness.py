#!/usr/bin/env python3
"""Agent-correctness Phase A gate (source-level).

Context: the 2026-10-15 "deepdive ai agent in chat, ai assistant, ai chat
bubble" study (two full file-by-file reads) found three correctness defects
on the user-facing agent path, each verified against source before the fix:

  P0-1  ANR — the PLAIN chat path (`bridge.submit` → `controller.submit` →
        `GgufLocalEngine.generate`) runs a blocking JNI inference call on the
        CALLING dispatcher; the screen's scope.launch is Main. The agent path
        already hops (`withContext(Dispatchers.Default)` in `submitAgent`) —
        the plain path did not. A long local answer blocks the UI thread for
        its full duration (ANR dialog).
  P0-2  PRIVACY — `submitAgent` handed the first configured cloud provider to
        `BrainToolAgent` unconditionally; its only privacy decision was
        `cloud.health().ready`. A SENSITIVE prompt (credential-shaped) + a
        READY cloud + Agent ON was uploaded, while the identical prompt in
        AUTO gets the controlled `LocalPreferred` outcome (IntelligenceRouter
        classifies; the agent path never did).
  P1-2  CANCEL — the bridge's `catch (t: Throwable)` mapped a Stop
        (or a model-swap / screen-close cancel) to `Failed("generation
        cancelled")`; only the user-Stop was guarded on the screen side, so a
        non-user cancel could surface as a failure and even overwrite a fresh
        Loading state after a resend.

This slice (Phase A — correctness, no behavior/surface changes):
  1. `LolaChatBridge.submit` wraps `controller.submit` in
     `withContext(Dispatchers.Default)` (mirrors `submitAgent`).
  2. `LolaChatBridge` catches `Cancelled` BEFORE `Throwable` in BOTH submit
     methods and returns `ChatBridgeState.Stopped` (P45: stop is not a
     failure).
  3. `LolaRuntimeController` owns ONE `ConversationMemory` (`agentMemory`,
     the fix for the deepdive P0 "the agent has no memory at all") and
     remembers user+assistant turns in both `submit` and `submitAgent`; the
     agent is constructed with that window (positional `memory`, appended
     LAST with a default — the 2-arg form still compiles).
  4. `submitAgent` classifies the prompt with the SAME `PrivacyClassifier`
     rules the router uses; Sensitive ⇒ `forceLocal` on `BrainToolAgent`
     (the cloud-READY path is short-circuited; the prompt is answered
     on-device and never uploaded). `BrainToolAgent.answer` gained a
     `forceLocal: Boolean = false` trailing default.
  5. `LolaChatBridge.onAgentEvent` is `@Volatile` (read on the Default
     dispatcher, written/cleared on Main — P2-1).

What this gate proves deterministically (stdlib, 0 model calls):
  1. bridge — the plain-path ANR hop, the Cancelled→Stopped mapping in BOTH
     methods (and BEFORE the generic catch), the @Volatile callback.
  2. controller — the owned `agentMemory`, `remember` in BOTH submit paths,
     the agent constructed with the window, the privacy classify + forceLocal
     hand-off.
  3. brain — `answer` still has `forceLocal` LAST with a default (the
     gate-pinned param order `(prompt, cancellation, onEvent, forceLocal)`
     holds — positional callers are unaffected).
  4. JVM falsification tests exist (executed in the Android APK job): the
     sensitive-prompt gate with a READY cloud, the previously-untested plain
     path, and the Cancelled→Stopped mapping.

The `agent_ui` gate's controller needle was relaxed from the exact
`BrainToolAgent(cloud, local).answer(clean, token, onEvent)` to the prefix
forms `BrainToolAgent(cloud, local` + `.answer(clean, token, onEvent` — the
k''' constructor-call relaxation: the two-arg call still compiles, and both
load-bearing facts (built from the two real providers; the gate-pinned
param order) are still asserted.

Usage: python3 lola_android_agent_correctness.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_agent_correctness_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    bridge = _read(main / "chat/LolaChatBridge.kt")
    controller = _read(main / "runtime/LolaRuntimeController.kt")
    brain = _read(main / "brain/BrainToolAgent.kt")
    bridge_t = _read(test / "chat/LolaChatBridgeAgentTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. bridge — P0-1 the plain-path ANR hop
    checks.append(("bridge_plain_submit_hops_off_main",
                   'withContext(Dispatchers.Default) { controller.submit(clean, mode) }' in bridge))
    # 2. bridge — P1-2 Cancelled→Stopped in BOTH methods, before Throwable
    plain_ok = bridge.count("ChatBridgeState.Stopped") >= 1 and "catch (e: Cancelled)" in bridge
    checks.append(("bridge_cancelled_maps_to_stopped",
                   plain_ok and bridge.count("catch (e: Cancelled)") == 2
                   # the typed catch must precede the generic one in both methods
                   and bridge.index("catch (e: Cancelled)") < bridge.index("catch (t: Throwable)")
                   and bridge.rindex("catch (e: Cancelled)") < bridge.rindex("catch (t: Throwable)")))
    # 3. bridge — P2-1 the event callback is @Volatile
    checks.append(("bridge_event_callback_volatile",
                   "@Volatile" in bridge
                   and "var onAgentEvent: ((AgentEvent) -> Unit)? = null" in bridge))

    # 4. controller — the memory fix (owned window + remembered in both paths)
    checks.append(("controller_owned_agent_memory",
                   "val agentMemory = ConversationMemory()" in controller
                   and "import com.msa.lola.brain.ConversationMemory" in controller))
    checks.append(("controller_remembers_both_paths",
                   controller.count('agentMemory.remember("user", clean)') == 2
                   and controller.count('agentMemory.remember("assistant"') == 2))
    # 5. controller — the agent is built with the window
    checks.append(("controller_agent_uses_window",
                   "BrainToolAgent(cloud, local, agentMemory).answer(clean, token, onEvent" in controller))
    # 6. controller — P0-2 the privacy gate: classify + forceLocal hand-off
    checks.append(("controller_privacy_gate",
                   "privacyClassifier.classify(clean)" in controller
                   and "sensitivity is PrivacySensitivity.Sensitive" in controller
                   and ".answer(clean, token, onEvent, forceLocal)" in controller))

    # 7. brain — forceLocal is LAST with a default (param order preserved)
    checks.append(("brain_force_local_trailing_default",
                   "forceLocal: Boolean = false" in brain
                   and "if (forceLocal || !cloud.health().ready) {" in brain))

    # 8. JVM falsification tests (executed in the Android APK job)
    checks.append(("jvm_sensitive_gate_test",
                   "submitAgent_sensitive_prompt_with_ready_cloud_stays_on_device" in bridge_t
                   and 'assertEquals(0, cloud.calls)' in bridge_t))
    checks.append(("jvm_plain_path_test",
                   "submit_normal_prompt_routes_to_cloud_and_maps_ready" in bridge_t))
    checks.append(("jvm_cancelled_stopped_test",
                   "submit_cancelled_maps_to_stopped_not_failed" in bridge_t
                   and "state is ChatBridgeState.Stopped" in bridge_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_agent_correctness",
        "phase": "agent-correctness-phase-a",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_agent_correctness_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
