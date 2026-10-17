# Chat history + UI recheck — v1

"Recheck all button and function, the UI is different from previous, please
improve the UI and function" (2026-10-16). Continuation of the chat-attachment
line (#221 → OCR #228): this slice fixes the chat screen's recheck findings.

Two follow-ups folded in the same day (Anam, 2026-10-17):
- **"chat/work chat/ai assistant/chat bubble must have independency chat
  history"** → per-surface history (below, §Independence).
- **"add multi agents/chat, can create 10 agents to identify their work - can
  select the capability professional type"** → the multi-agent roster
  (below, §Multi-agent).

## Recheck findings (each fixed)

1. **No chat history — the screen was a single self-replacing answer card.**
   Every send replaced the previous answer; a relaunch started blank. Anam's
   lola direction explicitly asks for *chat history persistence with
   callback/resume* and *new chat/session management*.
2. **Invisible attach feedback (functional bug).** `docStatus` only rendered
   inside the `pendingDoc?.let{}` chip block — but a failed OCR / unreadable
   read never created a chip, so tapping *attach* and getting
   `ocr_no_text_found` showed **nothing**.
3. **Dead buttons.** The response `Evidence`/`Flow`/`ActionRow` controls were
   wired to a no-op `onAction` default; follow-ups did nothing.
4. **No font-size control** (direction: editable parameters … font size).
5. **Settings: no view of saved providers.** Only the id typed into the form
   could be removed — a saved provider could not be listed, re-loaded, or
   deleted.
6. **Flat layout** — a single card left most of the phone empty between
   questions.

## Design

- **`chat/ChatHistory.kt`** (new): `StoredTurn` — one completed Q&A flattened
  for persistence (user prompt, answer text, provider/local labels, agent
  provenance via/status/rounds/tools, honest `error`/`stopped`, evidence state,
  ts). `ChatHistoryStore` — DataStore-backed (`chat_history` store, single
  `chat.turns` JSON-string pref → atomic whole-array writes). `open` methods so
  the bridge JVM test substitutes an in-memory double. **LOCAL_ONLY**: the blob
  carries only the user's own prompt + answer + public labels — NEVER a token
  (token stays in the Keystore-backed SecretStore, P19B/P42). Corrupt blob
  degrades to empty (never a crash).
- **`chat/LolaChatBridge.kt`**: `history` (private set), `historyStore`
  (null = in-memory, JVM tests), `resume()` (load on launch → restore the
  conversation), `newChat()` (clear log + store), `recordTurn(turn)` (append +
  persist).
- **`chat/ConversationView.kt`** (new): the conversation log — each turn
  renders as a Q&A PAIR (user bubble right/primaryContainer, answer card
  left/surfaceVariant); honest `STOPPED`/`ERROR` labels (not silently
  dropped); agent provenance card (via/rounds + "Tools the model called");
  timestamp HH:mm; auto-scroll to newest; empty state = friendly prompt (no
  fake answer); `FollowupChips` — tappable follow-ups that prefill the
  composer (the old ActionRow no-ops, now functional); `textScale` font
  scaling.
- **`chat/LolaLiveChatScreen.kt`** (rewritten): `Scaffold` + `TopAppBar`
  (title + AGENT/mode badge + **A−/A+** font + **New chat** + Provider) +
  model row + `ConversationView` + **always-visible** `docStatus` (fix #2) +
  attach chip + agent toggle + routing chips + functional follow-ups (fix #3) +
  composer (attach / Send-Run / Stop). The send handler records EVERY outcome
  as a turn (Ready → provenance+evidence, Failed → error, Stopped → stopped)
  so the log stays truthful. All gate-pinned needles kept verbatim
  (`agentMode`, `agentProgress`, `"agent • round"`, `current.agent`,
  `Tools the model called` (as `AGENT_TOOLS_HEADING`), `bridge.submitAgent
  (submitted)`, `if (agentMode) "Run" else "Send"`, `Text("attach")`,
  `OpenDocument(),`, `OfflineDocumentReader(AndroidPdfDocumentText(`,
  `Text("remove")`, `attachDocumentToPrompt(base, docName!!`,
  `pendingDoc = null`, `"Stop"`, `DisposableEffect`+`cancelAll()`,
  `stopRequested`, `LolaProviderSettingsScreen`+`showSettings`).
- **`MainActivity.kt`**: wires `bridge.historyStore = ChatHistoryStore(this)`
  (the composition root stays the only construction point; no router /
  no direct registerProviders).
- **`settings/LolaProviderSettingsScreen.kt`**: new "Configured providers"
  list — every saved provider (enabled + disabled) with its model, a **Load**
  (fills the form) and a **Delete** (removes config AND secret — the same
  two-store split the form writes).

## Independence (per-surface history)

`ChatSurface` names the four surfaces (`chat` / `work_chat` / `assistant` /
`bubble`). The store keeps ONE DataStore JSON pref per surface
(`chat.turns.<surface>`) — atomic whole-array writes; surfaces can never
share or cross-read history. The bridge's `surface` (default CHAT) is the
history it owns: `resume()` / `newChat()` act on exactly one surface, and
`recordTurn` STAMPS the surface onto every turn (defence-in-depth: even a
call site that forgets the stamp can't leak across surfaces). The main screen
drives the `chat` surface; the work-chat tab, AI assistant tab, and mini-chat
bubble (Anam's overlay direction) will each mount a bridge with their own
surface id — the persistence layer is surface-ready now.

## Multi-agent (10 agents, selectable professional type)

- **`chat/AgentProfiles.kt`** (new): `AgentCapability` — 10 professional
  types (Software Engineer, Data Analyst, Research Analyst, Writer/Editor,
  Translator, Teacher, Product Manager, Customer Support, Creative Designer,
  Generalist), each with a deterministic persona. `AgentProfile` (id + name +
  capability). `AgentProfileStore` — DataStore-backed roster, `MAX_AGENTS =
  10`, unique case-insensitive names, honest `NameTaken` / `AtCapacity` /
  `InvalidName` results (never a silent drop), corrupt blob degrades to empty.
  LOCAL_ONLY: names + capability ids only.
- **Persona wrapping is PURE**: `agentPersonaPrompt(agent, base)` —
  `agent == null` returns `base` BYTE-IDENTICAL (no agent = exactly the
  pre-multi-agent behaviour); otherwise the professional persona is prepended.
  The wrapper lives in the bridge at submit (both `submit` and `submitAgent`),
  so the ENGINE sees the persona while the STORED history keeps the user's
  clean prompt + an `agent = "Name (Capability)"` display label (the persona
  itself is never persisted).
- **UI**: top-bar **Agents** button → `LolaAgentsScreen` (name + capability
  chips → Create; tap a row to SELECT for this chat; Delete; honest
  at-capacity / name-taken feedback; 0/10 counter). The selected agent shows
  under the model row with a **clear** (back to the plain prompt); every
  answer bubble labels the agent that produced the work.

## Privacy invariants (unchanged)

LOCAL_ONLY: history is DataStore on-device; the blob never carries a token
(JVM-proven by `ChatHistoryTest.token_isNeverStoredInChatHistory`). No network
at any step of the chat UI.

## Backward-compat

The bridge with `historyStore == null` behaves as before (in-memory log only —
all pre-existing bridge/agent tests hold unchanged). `StoredTurn` defaults keep
every field optional; `ConversationView.textScale` defaults to 1f. No engine /
provider changes — this slice is UI + persistence only.

## Evidence

- Gates: `chat_attachments` 22/22, `document_ocr` 21/21, **`chat_history`
  36/36** (history + independence + multi-agent), `agent_ui` 21/21,
  `lifecycle_cancellation` 25/25, `minda_defaults` 11/11,
  `provider_factory` 20/20 — all GREEN; `py_compile` all `.py` OK; YAML OK;
  `lola_stack_verify.py` passes with the new `android_chat_history` stage.
- Full pytest: **1569 passed / 21 skipped**.
- JVM: `ChatHistoryTest` (6 incl. surface independence + token absence),
  `LolaChatBridgeHistoryTest` (6 incl. independent surfaces never share),
  `MultiAgentTest` (10: roster cap/unique/honest errors/relaunch/corrupt,
  persona purity, engine-sees-persona-but-history-stays-clean) — in the APK
  job.

## Registration

- `lola_stack_verify.py`: `_MODULES` + `_android_chat_history_ok()` +
  `android_chat_history` stage.
- `lola.py`: `--android-chat-history-smoke` + handler.
- `.github/workflows/toolchain-check.yml`: both path lists + compile list +
  smoke step.

## Out of scope (next)

- Mini chat overlay (draggable floating bubble over all tabs — already in
  Anam's direction; the app is currently single-screen so the overlay's host
  tabs land with a multi-tab shell).
- Per-session naming / multiple parallel conversations (currently one
  conversation + New-chat).
- Export/import of the history.

Merge = Fatah's call. Stacked on #228 (→ #221).
