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

SURFACE INDEPENDENCE (Anam, 2026-10-17: "chat/work chat/ai assistant/chat
bubble must have independency chat history"): the store is keyed PER SURFACE
(chatTurnsKey(surface) = chat.turns.<surface>), the ChatSurface enum names the
four surfaces, and the bridge STAMPS its surface onto every recorded turn —
two bridges on two surfaces can never share or cross-read history.

MULTI-AGENT (Anam, 2026-10-17: "add multi agents/chat, can create 10 agents
to identify their work - can select the capability professional type"):
chat/AgentProfiles (AgentCapability — 10 professional types each with a
deterministic persona; AgentProfile; AgentProfileStore — DataStore-backed,
MAX_AGENTS=10 cap, unique case-insensitive names, honest
NameTaken/AtCapacity/InvalidName) + the PURE persona wrapper
(agentPersonaPrompt: null agent = byte-identical prompt) + the bridge
(agentStore/selectedAgent, the persona is wrapped at submit in BOTH paths,
recordTurn stamps the "Name (Capability)" label) + the UI (Agents button →
LolaAgentsScreen create/select/delete; selected-agent indicator + clear; the
answer bubble shows which agent produced the work).

OFFLINE MODEL DOWNLOAD (Anam, 2026-10-17: "need to offline model download"):
model/GgufModelDownloader (ModelCatalog — curated https HF allow-list;
ModelTransport seam + HttpURLConnection impl; GgufModelDownloader — https-
only, counting stream with P45 Cancellation (cancel -> DownloadCancelled ->
store deletes the .part, nothing half-activated); store.import validates the
GGUF magic) + AndroidModelLoader.downloadAndLoad (IO dispatcher, honest
ProviderHealth on cancel/fail) + chat/ModelDialog (catalog download with
live progress + Cancel, SAF import kept) wired into the chat model row
("Models" button).

Deterministic, stdlib, no Android, no network, 0 model calls (43 checks).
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
    agents = _read(main / "chat/AgentProfiles.kt")
    agents_ui = _read(main / "chat/LolaAgentsScreen.kt")
    bridge = _read(main / "chat/LolaChatBridge.kt")
    screen = _read(main / "chat/LolaLiveChatScreen.kt")
    view = _read(main / "chat/ConversationView.kt")
    settings = _read(main / "settings/LolaProviderSettingsScreen.kt")
    hub = _read(main / "settings/LolaSettingsHubScreen.kt")
    main_act = _read(main / "MainActivity.kt")
    hist_t = _read(test / "chat/ChatHistoryTest.kt")
    bridge_t = _read(test / "chat/LolaChatBridgeHistoryTest.kt")
    ma_t = _read(test / "chat/MultiAgentTest.kt")
    model_dn = _read(main / "model/GgufModelDownloader.kt")
    model_dn_t = _read(test / "model/GgufModelDownloaderTest.kt")
    model_ui = _read(main / "chat/ModelDialog.kt")
    model_l = _read(main / "model/AndroidModelLoader.kt")

    checks: list[tuple[str, bool]] = []

    # 1. ChatHistory — the persisted conversation model + store
    checks.append(("history_stored_turn",
                   "data class StoredTurn" in history
                   and "val user: String" in history
                   and "val via: String" in history and "val rounds: Int" in history
                   and "val evidence: String" in history and "val ts: Long" in history))
    # Surface independence: the ChatSurface enum names the four surfaces.
    checks.append(("history_surface_enum",
                   "enum class ChatSurface" in history
                   and 'CHAT("chat")' in history and 'WORK_CHAT("work_chat")' in history
                   and 'ASSISTANT("assistant")' in history and 'BUBBLE("bubble")' in history))
    # One DataStore key PER surface (the independence mechanism).
    checks.append(("history_per_surface_key",
                   "internal fun chatTurnsKey(surface: String)" in history
                   and '"chat.turns.$surface"' in history
                   and "open suspend fun load(surface: String)" in history
                   and "open suspend fun save(surface: String, turns" in history
                   and "open suspend fun clear(surface: String)" in history))
    checks.append(("history_local_only_no_token",
                   "LOCAL_ONLY" in history
                   and "fun toJson()" in history and "fromJson(o: JSONObject)" in history))
    checks.append(("history_store_datastore",
                   "class ChatHistoryStore" in history
                   and "preferencesDataStore(name = \"chat_history\")" in history
                   and "stringPreferencesKey(\"chat.turns" in history))
    checks.append(("history_corrupt_degrades",
                   "catch (_: Exception)" in history and "emptyList()" in history))

    # 2. bridge — accumulates + persists + resumes + new chat
    checks.append(("bridge_history_var",
                   "var history: List<StoredTurn>" in bridge and "historyStore" in bridge))
    checks.append(("bridge_record_turn",
                   "suspend fun recordTurn(turn: StoredTurn)" in bridge
                   and "turn.copy(surface = surface, agent" in bridge
                   and "history + stamped" in bridge and "historyStore?.save(surface" in bridge))
    checks.append(("bridge_surface_var",
                   "var surface: String" in bridge and "ChatSurface.CHAT.id" in bridge))
    checks.append(("bridge_resume",
                   "suspend fun resume()" in bridge and "store.load(surface)" in bridge))
    checks.append(("bridge_new_chat",
                   "suspend fun newChat()" in bridge
                   and "history = emptyList()" in bridge and "historyStore?.clear(surface)" in bridge))

    # 3. screen — conversation + always-visible attach status + functional
    #    follow-ups + font size + new chat; records every outcome (Ready/
    #    Failed/Stopped) so the log stays truthful.
    checks.append(("screen_conversation_view",
                   "ConversationView(" in screen and "history = turns" in screen
                   # recheck #2: turns is the screen-local observable mirror
                   # of the (plain, non-observable) bridge.history, synced at
                   # resume + every recordTurn — pin the sync, not the var.
                   and "turns = bridge.history" in screen))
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
    checks.append(("view_empty_state_stripped",
                   # recheck #3 ("that is not in plan"): the "LOLA" hero +
                   # pitch and the follow-up SUGGESTION chips are gone — the
                   # empty state is the plain prompt (positive form so an
                   # empty tree still goes RED).
                   '"Ask LOLA anything."' in view
                   and "fun FollowupChips(" not in view
                   and "displaySmall" not in view))
    checks.append(("screen_font_scale",
                   # recheck #4: A−/A+ moved to the Settings hub (Chat category)
                   # — the hub applies the same 0.8..1.5 bounds and writes
                   # through its onTextScale callback (observable, recheck #2).
                   "coerceAtMost(1.5f)" in hub and "coerceAtLeast(0.8f)" in hub
                   and "onTextScale" in hub
                   and '"Settings"' in screen and "showHub" in screen))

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
    checks.append(("view_no_unplanned_chips",
                   # recheck #3: no suggested follow-up chips in the view.
                   # Anchored to a positive presence so an empty tree still
                   # goes RED (a bare negative is vacuously true on "").
                   "fun TurnPair(" in view
                   and "FollowupChips" not in view
                   and "onFollowup" not in view))
    checks.append(("view_font_scale",
                   "textScale: Float" in view and "fontSize * textScale" in view))

    # 5. settings — the configured-providers list (was missing: only the form's
    #    id could be removed).
    checks.append(("settings_configured_list",
                   "ConfiguredProvidersList(" in settings and '"Configured providers:"' in settings
                   and "onLoad(cfg)" in settings and 'Text("Delete")' in settings
                   and "configRepo.remove(cfg.id)" in settings and "secrets.delete(cfg.id)" in settings))

    checks.append(("view_agent_label",
                   "turn.agent.isNotBlank()" in view and "Text(turn.agent" in view))

    # 6. composition root wires the store (LOCAL_ONLY, no token).
    checks.append(("main_wires_history_store",
                   "ChatHistoryStore(" in main_act and "bridge.historyStore" in main_act))

    # 4f. Offline model download (Anam: "need to offline model download")
    checks.append(("model_catalog_allow_list",
                   "object ModelCatalog" in model_dn
                   and "ALL: List<ModelCatalogItem>" in model_dn
                   and "huggingface.co" in model_dn
                   and "approxSizeLabel" in model_dn))
    checks.append(("model_downloader_seam",
                   "interface ModelTransport" in model_dn
                   and "fun open(item: ModelCatalogItem): ModelHttpResult" in model_dn
                   and "class HttpUrlModelTransport : ModelTransport" in model_dn
                   and "fun download(" in model_dn
                   and "startsWith(\"https://\")" in model_dn
                   and "class DownloadCancelled" in model_dn))
    checks.append(("model_download_cancellation",
                   "cancellation.cancelled" in model_dn and "DownloadCancelled()" in model_dn
                   and "DownloadStream(" in model_dn))
    checks.append(("model_loader_download",
                   "suspend fun downloadAndLoad(" in model_l
                   and "withContext(Dispatchers.IO)" in model_l
                   and "\"Model download cancelled\"" in model_l))
    checks.append(("model_dialog_ui",
                   "fun ModelDialog(" in model_ui
                   and "ModelCatalog.ALL.forEach" in model_ui
                   and "DownloadTokens.register" in model_ui and "DownloadTokens.cancel" in model_ui
                   and "LinearProgressIndicator" in model_ui
                   and '"Import a .gguf from this device"' in model_ui))
    checks.append(("model_dialog_wired_in_chat",
                   "ModelDialog(modelLoader" in screen and '"Models"' in hub
                   and "showModels" in screen and "onManageModels" in hub))
    checks.append(("jvm_model_download_tests",
                   "class GgufModelDownloaderTest" in model_dn_t
                   and "downloads_stores_and_activates_a_valid_gguf" in model_dn_t
                   and "cancel_mid_stream_deletes_part_and_activates_nothing" in model_dn_t
                   and "non_https_url_is_rejected" in model_dn_t
                   and "catalog_is_a_curated_https_allow_list" in model_dn_t))

    # 4b. Multi-agent — the roster + pure persona wrapper
    checks.append(("agent_capability_enum",
                   "enum class AgentCapability" in agents
                   and "SOFTWARE_ENGINEER" in agents and "DATA_ANALYST" in agents
                   and "WRITER" in agents and "TEACHER" in agents
                   and "GENERALIST" in agents and "val persona: String" in agents))
    checks.append(("agent_profile_store",
                   "open class AgentProfileStore" in agents
                   and "const val MAX_AGENTS = 10" in agents
                   and "sealed interface AgentResult" in agents
                   and "AgentResult.NameTaken" in agents and "AgentResult.AtCapacity" in agents
                   and "AgentResult.InvalidName" in agents
                   and "ignoreCase = true" in agents
                   and "preferencesDataStore(name = \"agents\")" in agents))
    checks.append(("agent_persona_pure",
                   "fun agentPersonaPrompt(agent: AgentProfile?, base: String)" in agents
                   and "if (agent == null) return base" in agents))

    # 4c. bridge — agent wiring (persona at submit in BOTH paths; label on the turn)
    checks.append(("bridge_agent_wiring",
                   "var selectedAgent: AgentProfile? = null" in bridge
                   and "var agentStore: AgentProfileStore? = null" in bridge
                   and "controller.submit(agentPersonaPrompt(selectedAgent, clean), mode)" in bridge
                   and "controller.submitAgent(agentPersonaPrompt(selectedAgent, clean))" in bridge
                   and '"${it.name} (${it.capability.label})"' in bridge))

    # 4d. screen — the multi-agent UI (recheck #4: the "Agents" entry point
    #     moved to the Settings hub; the manager itself is still opened from
    #     the chat screen, as before)
    checks.append(("screen_agents_ui",
                   "LolaAgentsScreen(" in screen and '"Agents"' in hub
                   and "showAgents" in screen and "onManageAgents" in hub
                   and "bridge.selectedAgent" in screen and "bridge.agentStore" in screen
                   and "AgentProfileStore(" in main_act))
    checks.append(("agents_screen_create_select",
                   "fun LolaAgentsScreen(" in agents_ui
                   and "store.add(name, capability)" in agents_ui
                   and "AgentResult.AtCapacity" in agents_ui
                   and "AgentCapability.entries.forEach" in agents_ui
                   and "store.remove(agent.id)" in agents_ui
                   and "onSelect(null)" in agents_ui))

    # 4f. Recheck #4 (2026-10-17, "show what is needed, the rest put in
    #     setting or category, rearrange all button") — the Settings hub
    #     exists with its categories, and the chat surface is decluttered:
    #     only New chat + Settings remain in the header; the A−/A+ font row
    #     and the "Agents" button are GONE from the chat screen (they now
    #     live in the hub). Pure-negative checks are anchored to a positive
    #     presence (the "Settings" button) so an empty tree still goes RED.
    checks.append(("hub_screen_categories",
                   "fun LolaSettingsHubScreen(" in hub
                   and '"Chat"' in hub and '"Agents"' in hub
                   and '"Models"' in hub and '"Cloud provider"' in hub
                   and "onManageProviders" in hub))
    checks.append(("hub_reachable_from_chat",
                   "LolaSettingsHubScreen(" in screen and '"Settings"' in screen
                   and "showHub" in screen))
    checks.append(("header_rearranged",
                   '"New chat"' in screen and '"Settings"' in screen
                   and '"Provider"' not in screen))
    checks.append(("font_controls_out_of_chat",
                   '"Settings"' in screen
                   and '"A−"' not in screen and '"A+"' not in screen))
    checks.append(("agents_button_out_of_chat",
                   '"Settings"' in screen and '"Agents"' not in screen))

    # 4e. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_multiagent_tests",
                   "class MultiAgentTest" in ma_t
                   and "cap_at_ten_agents_is_honest_not_silent" in ma_t
                   and "names_are_unique_case_insensitive" in ma_t
                   and "persona_prompt_is_byte_identical_without_an_agent" in ma_t
                   and "selected_agent_persona_reaches_the_engine_but_history_keeps_clean_prompt" in ma_t))
    checks.append(("jvm_history_store_tests",
                   "class ChatHistoryTest" in hist_t
                   and "saveThenLoad_roundTrip" in hist_t
                   and "independent_surfaces_keep_independent_histories" in hist_t
                   and "token_isNeverStoredInChatHistory" in hist_t
                   and "corruptedBlob_degradesToEmpty_not_a_crash" in hist_t))
    checks.append(("jvm_bridge_history_tests",
                   "class LolaChatBridgeHistoryTest" in bridge_t
                   and "recordTurn_accumulates_history_in_order" in bridge_t
                   and "recordTurn_persists_when_a_store_is_wired" in bridge_t
                   and "independent_surfaces_never_share_history" in bridge_t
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
