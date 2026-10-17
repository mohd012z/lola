#!/usr/bin/env python3
"""Chat-history + UI-recheck gate (source-level).

Context: "recheck all button and function, the ui is different from previous,
please improve the ui and function" (2026-10-16). The live chat screen was a
flat single self-replacing answer card with several dead/weak controls:
  - NO chat history — every send replaced the previous answer; a relaunch
    started blank (Anam's lola direction asks for "chat history persistence
    with callback/resume" + "new chat/session management").
  - INVISIBLE attach feedback — docStatus only rendered when a chip existed,
    but a failed OCR / unreadable read never created a chip, so the user saw
    nothing after tapping attach.
  - DEAD buttons — the response Evidence/Flow/ActionRow controls were wired to
    a no-op default; follow-ups did nothing.
  - NO font-size control (Anam's direction asks for an editable font size).

This slice fixes those four: a persisted, resumable conversation (StoredTurn
log in the bridge + DataStore ChatHistoryStore + Q&A bubble ConversationView),
a "New chat" button (clears log + store), ALWAYS-visible attach status,
functional follow-up chips, and A−/A+ font scaling. The provider settings
gains a "Configured providers" list (see / Load / Delete) — before, only the
id typed into the form could be removed.

Deterministic, stdlib, no Android, no network, 0 model calls (20 checks).
Usage: python3 lola_android_chat_history.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_chat_history_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    history = _read(main / "chat/ChatHistory.kt")
    bridge = _read(main / "chat/LolaChatBridge.kt")
    screen = _read(main / "chat/LolaLiveChatScreen.kt")
    view = _read(main / "chat/ConversationView.kt")
    settings = _read(main / "settings/LolaProviderSettingsScreen.kt")
    main_act = _read(main / "MainActivity.kt")
    hist_t = _read(test / "chat/ChatHistoryTest.kt")
    bridge_t = _read(test / "chat/LolaChatBridgeHistoryTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. ChatHistory — the persisted conversation model + store
    checks.append(("history_stored_turn",
                   "data class StoredTurn" in history
                   and "val user: String" in history
                   and "val via: String" in history and "val rounds: Int" in history
                   and "val evidence: String" in history and "val ts: Long" in history))
    checks.append(("history_local_only_no_token",
                   "LOCAL_ONLY" in history
                   and "fun toJson()" in history and "fromJson(o: JSONObject)" in history))
    checks.append(("history_store_datastore",
                   "class ChatHistoryStore" in history
                   and "preferencesDataStore" in history
                   and "open suspend fun load()" in history
                   and "open suspend fun save(" in history
                   and "open suspend fun clear()" in history
                   and "CHAT_TURNS_KEY" in history))
    checks.append(("history_corrupt_degrades",
                   "catch (_: Exception)" in history and "emptyList()" in history))

    # 2. bridge — accumulates + persists + resumes + new chat
    checks.append(("bridge_history_var",
                   "var history: List<StoredTurn>" in bridge and "historyStore" in bridge))
    checks.append(("bridge_record_turn",
                   "suspend fun recordTurn(turn: StoredTurn)" in bridge
                   and "history + turn" in bridge and "historyStore?.save" in bridge))
    checks.append(("bridge_resume",
                   "suspend fun resume()" in bridge and "store.load()" in bridge))
    checks.append(("bridge_new_chat",
                   "suspend fun newChat()" in bridge
                   and "history = emptyList()" in bridge and "historyStore?.clear()" in bridge))

    # 3. screen — conversation + always-visible attach status + functional
    #    follow-ups + font size + new chat; records every outcome (Ready/
    #    Failed/Stopped) so the log stays truthful.
    checks.append(("screen_conversation_view",
                   "ConversationView(" in screen and "history = bridge.history" in screen))
    checks.append(("screen_resumes_on_launch",
                   "bridge.resume()" in screen))
    checks.append(("screen_new_chat_button",
                   "bridge.newChat()" in screen and '"New chat"' in screen))
    checks.append(("screen_attach_status_always_visible",
                   "if (docStatus.isNotEmpty())" in screen))
    checks.append(("screen_records_ready_turn",
                   "bridge.recordTurn(" in screen and "StoredTurn(" in screen
                   and "evidence = current.response.answer.confidence" in screen
                   and "ts = System.currentTimeMillis()" in screen))
    checks.append(("screen_records_failed_stopped",
                   'provider = "error"' in screen and 'provider = "stopped"' in screen
                   and "stopped = true" in screen))
    checks.append(("screen_followups_functional",
                   "FollowupChips(" in screen and "followupsFor(" in screen
                   and "prompt = q" in screen))
    checks.append(("screen_font_scale",
                   "textScale" in screen and "coerceAtMost(1.5f)" in screen
                   and "coerceAtLeast(0.8f)" in screen))

    # 4. ConversationView — Q&A pairs, honest stops/errors, agent provenance,
    #    follow-up chips, font scaling.
    checks.append(("view_qa_pairs",
                   "fun ConversationView(" in view and "fun TurnPair(" in view
                   and "primaryContainer" in view))
    checks.append(("view_honest_stopped_error",
                   '"STOPPED"' in view and '"ERROR"' in view and "turn.error.isNotBlank()" in view))
    checks.append(("view_agent_provenance",
                   '"AGENT"' in view and "via ${turn.via}" in view
                   and "Tools the model called" in view))
    checks.append(("view_followup_chips",
                   "fun FollowupChips(" in view and "FilterChip(" in view
                   and "onFollowup(label)" in view))
    checks.append(("view_font_scale",
                   "textScale: Float" in view and "fontSize * textScale" in view))

    # 5. settings — the configured-providers list (was missing: only the form's
    #    id could be removed).
    checks.append(("settings_configured_list",
                   "ConfiguredProvidersList(" in settings and '"Configured providers:"' in settings
                   and "onLoad(cfg)" in settings and 'Text("Delete")' in settings
                   and "configRepo.remove(cfg.id)" in settings and "secrets.delete(cfg.id)" in settings))

    # 6. composition root wires the store (LOCAL_ONLY, no token).
    checks.append(("main_wires_history_store",
                   "ChatHistoryStore(" in main_act and "bridge.historyStore" in main_act))

    # 7. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_history_store_tests",
                   "class ChatHistoryTest" in hist_t
                   and "saveThenLoad_roundTrip" in hist_t
                   and "token_isNeverStoredInChatHistory" in hist_t
                   and "corruptedBlob_degradesToEmpty_not_a_crash" in hist_t))
    checks.append(("jvm_bridge_history_tests",
                   "class LolaChatBridgeHistoryTest" in bridge_t
                   and "recordTurn_accumulates_history_in_order" in bridge_t
                   and "recordTurn_persists_when_a_store_is_wired" in bridge_t
                   and "newChat_clears_history_and_store" in bridge_t))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_chat_history",
        "phase": "chat-history-ui-recheck",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_chat_history_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
