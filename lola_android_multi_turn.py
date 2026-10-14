#!/usr/bin/env python3
"""Minda multi-turn gate (source-level; follow-up to P42 + Minda defaults).

Context: the 2026-10-14 gap analysis showed lola's provider sent a single
user message per call — `ConversationMemory.contextFor()` collapsed the whole
history into a string blob that became the SYSTEM message, so the cloud model
never saw a real multi-turn conversation. That blocks coherent follow-ups and
the later tool-calling slice.

This phase makes the provider send a REAL `messages[]` array:
  [system?] + [each retained turn as its own role/content entry] + user(prompt)

Architecture invariants preserved:
  - Backward compatible: `GenerateRequest.history` and
    `ExternalBrainRequest.history` default to empty, so every existing caller
    and test emits the EXACT pre-multi-turn shape ([system?] + user).
  - No double-send: when history is present the string `context` is NOT also
    sent as `system` (the adapter suppresses it) — the conversation is not
    transmitted twice.
  - The current prompt is NOT in the history; it travels as `prompt` and
    becomes the final user message (no self-echo).

What this gate proves deterministically (stdlib, 0 model calls):
  1. engine/AIProvider — a ChatMessage type exists and GenerateRequest carries
     an optional `history` list defaulting to empty.
  2. engine/OpenAiCompatibleProvider — the provider appends each history turn
     as its own messages[] entry, and the current prompt is the final user
     message (the legacy two-message shape is preserved when history is empty).
  3. brain/ConversationMemory — a structured `historyFor()` accessor exposes
     the retained turns (the current prompt is not folded in).
  4. brain/BrainOrchestrator — hands `memory.historyFor(...)` to the external
     request (the multi-turn wiring at the brain seam).
  5. brain/EngineProviderAdapter — maps request.history onto
     GenerateRequest.history, and suppresses the legacy `system=context`
     fallback when history is present (no double-send).

Usage: python3 lola_android_multi_turn.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_multi_turn_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    ai = _read(main / "engine/AIProvider.kt")
    provider = _read(main / "engine/OpenAiCompatibleProvider.kt")
    memory = _read(main / "brain/ConversationMemory.kt")
    orchestrator = _read(main / "brain/BrainOrchestrator.kt")
    adapter = _read(main / "brain/EngineProviderAdapter.kt")
    provider_t = _read(test / "engine/OpenAiCompatibleProviderTest.kt")
    adapter_t = _read(test / "brain/EngineProviderAdapterTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. engine contract: ChatMessage + optional history on GenerateRequest
    checks.append(("chat_message_type",
                   re.search(r"^\s*data class ChatMessage\(", ai, re.M) is not None))
    checks.append(("generate_request_has_history",
                   "val history: List<ChatMessage> = emptyList()" in ai
                   or re.search(r"history:\s*List<ChatMessage>\s*=\s*emptyList\(\)", ai) is not None))

    # 2. provider: each history turn becomes its own messages[] entry; the
    #    current prompt is the final user message; empty history is legacy.
    checks.append(("provider_emits_history_entries",
                   "request.history.forEach" in provider
                   and 'put("role", turn.role).put("content", turn.content)' in provider))
    checks.append(("provider_prompt_is_final_user",
                   'put("role", "user").put("content", request.prompt)' in provider))

    # 3. memory: structured history accessor that excludes the current prompt
    checks.append(("memory_history_accessor",
                   "fun historyFor(" in memory and "turns.toList()" in memory))

    # 4. orchestrator: wires memory.historyFor into the external request
    checks.append(("orchestrator_sends_structured_history",
                   "memory.historyFor(" in orchestrator
                   and "history = history" in orchestrator))

    # 5. adapter: maps history and suppresses legacy system when history present
    checks.append(("adapter_maps_history",
                   "request.history.map { ChatMessage(" in adapter
                   and "history = history" in adapter))
    checks.append(("adapter_suppresses_system_when_history",
                   'if (history.isEmpty()) request.context' in adapter))

    # 6. JVM tests exist (executed in the Android APK job — no local SDK)
    checks.append(("jvm_provider_multi_turn_test",
                   "multiTurnHistoryBecomesMessagesArray" in provider_t
                   and "ChatMessage(" in provider_t))
    checks.append(("jvm_provider_legacy_shape_test",
                   "emptyHistoryPreservesLegacyTwoMessageShape" in provider_t))
    checks.append(("jvm_adapter_history_test",
                   "history maps to provider messages and suppresses legacy system" in adapter_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_multi_turn",
        "phase": "multi-turn",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_multi_turn_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
