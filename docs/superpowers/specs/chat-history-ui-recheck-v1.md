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
- **"need to offline model download"** → the curated https model catalog +
  cancellable downloader (below, §Offline model download).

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

## Offline model download ("need to offline model download")

A fresh install had no way to get a GGUF on the device except the SAF picker
(the file had to already be there) — defeating offline-first. Now:
- **`model/GgufModelDownloader.kt`** (new): `ModelCatalog` — a curated
  https-only allow-list of 4 small/medium GGUFs (HuggingFace `resolve`
  URLs: SmolLM2 135M/360M Q8_0, Qwen2.5 0.5B Q8_0, Qwen2.5 1.5B Q4_0).
  `ModelTransport` seam (pure JVM; `HttpUrlModelTransport` =
  HttpURLConnection GET + redirect-follow) → the download loop is unit-
  testable with a fake stream. `GgufModelDownloader.download` — https-only
  check, counting stream (progress callbacks), **P45 Cancellation**
  (cancel → `DownloadCancelled` on the next read → the store's import catch
  deletes the `.part` — no half-model is ever activated), then
  `store.import` (existing: magic validation + atomic rename + setActive).
- **`AndroidModelLoader.downloadAndLoad`**: runs on `Dispatchers.IO` (the
  1 MB-chunk copy + native load must not ANR the main thread), fires
  `onModelSwitch` (same P45 contract as a SAF import — cancels any
  superseded session), returns honest `ProviderHealth` on cancel/failure.
- **`chat/ModelDialog.kt`** (new): the **Models** dialog replacing the
  picker-only row — catalog rows with Download (+ live progress + Cancel),
  "Import a .gguf from this device" (the pre-existing SAF path, kept), and
  the privacy note (the download fetches the MODEL only — prompts never
  leave the device; LOCAL_ONLY inference still holds after).
- **Privacy**: the download is an EXPLICIT user action, https-only, from a
  hand-picked allow-list — it fetches the model file, never the prompt.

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
  43/43** (history + independence + multi-agent + offline model download),
  `agent_ui` 21/21, `lifecycle_cancellation` 25/25, `minda_defaults` 11/11,
  `provider_factory` 20/20 — all GREEN; `py_compile` all `.py` OK; YAML OK;
  `lola_stack_verify.py` passes with the `android_chat_history` stage.
- Full pytest: **1569 passed / 21 skipped**.
- JVM: `ChatHistoryTest` (6), `LolaChatBridgeHistoryTest` (6),
  `MultiAgentTest` (10), `GgufModelDownloaderTest` (6: valid-GGUF
  store+activate+progress, cancel-mid-stream deletes .part + activates
  nothing, bad magic honest, non-https rejected, curated allow-list,
  cancel→honest health) — in the APK job.

## Registration

- `lola_stack_verify.py`: `_MODULES` + `_android_chat_history_ok()` +
  `android_chat_history` stage.
- `lola.py`: `--android-chat-history-smoke` + handler.
- `.github/workflows/toolchain-check.yml`: both path lists + compile list +
  smoke step.

## Recheck #2 (2026-10-17: "u messup the ui and integration")

Two real defects, verified by re-reading the screen against `git show
8e4dd3f` (the app's previous look):

1. **Header identity** — recheck #1's `TopAppBar` crammed five `TextButton`s
   (A−, A+, Agents, New chat, Provider) into the header: it overflowed a
   phone and the app no longer looked like the app. Fix: the header is
   restored VERBATIM (plain Row: `LOLA` + mode + `Provider`); the new
   controls live on a slim second Row. Composer order also restored to the
   original `[field][Send/Run][attach]` (recheck #1 had `attach` before
   Send). Early-return full-screen switches verified safe (Compose slot
   table keeps `remember`ed state) — NOT "fixed".
2. **Integration: non-observable state** — `bridge.history` and
   `bridge.selectedAgent` are plain Kotlin `var`s, not Compose state. A
   layout reading them only recomposes when ANOTHER observable in the same
   frame changes; on relaunch-resume (or an agent change with no other
   state write) the log/indicator can render stale or empty. Fix:
   screen-local observable mirrors (`var turns`, `var selectedAgent`)
   synced at every mutation point (resume, recordTurn×3, newChat, select,
   clear); `ConversationView`/follow-ups read `turns`.
3. Gate needle re-anchored (stacked-phase rule): `screen_conversation_view`
   pins `history = turns` + `turns = bridge.history` (the mirror + its
   sync) instead of `history = bridge.history`.

New K2 trap learned: `mutableListOf<String>` (no `()`) = "Property access
cannot have explicit type arguments"; bare `mutableListOf()` can fail
inference — `mutableListOf<String>()` is the shape.

### Evidence (recheck #2)

- Gates: `chat_history` **43/43**, `chat_attachments` 22/22,
  `document_ocr` 21/21, `agent_ui` 21/21, `lifecycle_cancellation` 25/25,
  `tool_agent` 20/20 — all GREEN; `py_compile` OK.
- Full pytest: **1569 passed / 21 skipped** (30 subtests).
- JVM: **238 run / 0 failed / 1 skipped** (`:app:testDebugUnitTest`),
  `:app:assembleDebug` BUILD SUCCESSFUL; APK jar holds 21
  `mlkit-google-ocr-models/` entries + 14 DEX (LOCAL_ONLY proof).
- Commit `237c949` on `feat/document-ocr-offline-scanned-20261016`, PR #228
  MERGEABLE against #221.

## Recheck #3 (2026-10-17: "recheck the ui, that is not in plan")

Audit of the as-built UI element-by-element against the documented plan
(Anam's lola direction + this spec's requests). Stripped — NOT asked for:

1. **"LOLA" hero + pitch empty state** (recheck #1) — back to the plain
   `Ask LOLA anything.` (the pre-recheck empty state).
2. **Follow-up SUGGESTION chips** (`followupsFor` / `FollowupChips`,
   "Explain that in more detail", …) — recheck #1 turned the old dead
   buttons into suggested prompts; the plan was FIX the dead buttons, not
   add suggested prompts. Removed from screen + view.
3. **Per-bubble timestamps** (`tsTime`) — chrome, not in plan. Removed.

Kept (every element traces to a documented request): header (pre-recheck
landmark), A−/A+ (font-size param), Agents (multi-agent request), New chat
(session mgmt), Models (catalog download request), Q&A feed + resume
(history persistence request), attach chip + always-visible status
(attachments request), agent toggle + routing chips (Phase A), agent
provenance card (agent tools), per-turn agent label ("identify their work").

Gates re-anchored (stacked-phase rule): `view_empty_state_stripped` +
`view_no_unplanned_chips` (both anchored to positive presence so an empty
tree still goes RED — a bare `not in` is vacuously true on "").

### Evidence (recheck #3)

- Gates: `chat_history` **43/43** (incl. both wrapper tests),
  `chat_attachments` 22/22, `document_ocr` 21/21, `agent_ui` 21/21,
  `lifecycle_cancellation` 25/25, `tool_agent` 20/20.
- JVM: **238 run / 0 failed / 1 skipped**; `assembleDebug` BUILD SUCCESSFUL.
- Full pytest: 1569 passed / 21 skipped.

## Recheck #4 (2026-10-17: "create better ui show what is needed, the rest put in setting or category, rearrange all button")

**Verdict: the chat surface was carrying 5 control rows + 7 buttons.**
Anam's rule (also in his `ui_redesign_preference`): show only what is needed
on the chat screen; the rest goes to **settings or a category**; rearrange
every button to a better function. Applied:

### What the chat screen KEEPS (answering needs)

- **Header (rearranged):** `[LOLA  mode] ……… [New chat] [Settings]`.
  Header identity preserved (plain row, no app bar — recheck #2 rule). The
  `Provider` button leaves (→ hub); the mode label moves next to LOLA.
- **Model STATUS line** (quiet text, not a control — state stays visible,
  management moves to the hub).
- **Selected-agent chip + clear** (the ACTIVE choice; its manager moves to
  the hub — same reasoning as the agent toggle staying on the surface).
- **Conversation** (Q&A pairs, agent provenance, honest errors).
- **Attachment chip + read status** (always-visible, recheck #1).
- **Agent toggle (FilterChip)** — answering mode, a primary decision.
- **Routing chips** LOCAL_ONLY / AUTO / HYBRID / CLOUD — where the answer
  comes from, a primary decision (now 4 chips, scrollable).
- **Composer** `[field] [Send/Run] [attach]` — unchanged order.

### What MOVES to the categorized Settings hub (NEW `LolaSettingsHubScreen`)

- **Chat** → font size A− / A+ (0.8..1.5, the documented editable
  parameter). Observable: the hub writes through its `onTextScale` callback
  so the conversation recomposes (recheck #2's plain-var rule).
- **Agents** → Manage agents (opens `LolaAgentsScreen`, unchanged).
- **Models** → current status + Manage models (opens `ModelDialog`,
  unchanged).
- **Cloud provider** → Configure (opens `LolaProviderSettingsScreen`,
  unchanged — keys, priority, test connection).

### Gate re-anchors (stacked-phase rule)

- `screen_font_scale`: bounds now pinned in the HUB (`coerceAtMost(1.5f)`,
  `coerceAtLeast(0.8f)`, `onTextScale`) + `Settings`/`showHub` in screen.
- `screen_agents_ui`: `"Agents"` pin moves to the hub; screen keeps
  `LolaAgentsScreen(` + `showAgents` + `onManageAgents`.
- `model_dialog_wired_in_chat`: `"Models"` pin moves to the hub.
- NEW (5): `hub_screen_categories`, `hub_reachable_from_chat`,
  `header_rearranged` (`Provider` gone from screen),
  `font_controls_out_of_chat`, `agents_button_out_of_chat` — the two
  pure-negative checks are anchored to the positive `"Settings"` presence
  so an empty tree still goes RED (recheck #3 lesson).
- RED on base with the new gate: 48 checks, 5 fail (exactly the re-anchored
  ones). GREEN on tree: 48/48.

**Evidence (recheck #4):** gate 48/48; JVM + build in this commit; the
hub holds no state of its own (font via callback; everything else is a
navigation callback into the same screens the chat used).

## Recheck #5 (2026-10-17: "use lola aigentic ui and combine in lola" + "dont overlap the android notification header" + "add selection agent, on above chat box" + "check manage model, cloud provider etc")

### LOLA Aigentic UI combined into native lola

The old WebView app (commit `1b640d8`, `app/app/src/main/assets/index.html`)
had a distinctive dark-navy identity: `--bg:#07101c`, `--panel:#101a2d`,
`--panel2:#0b1526`, `--line:#273a59`, `--text:#edf4ff`, `--muted:#9fb1cc`,
`--accent:#77a9ff`, `--ok:#58d7a7`, `--warn:#ffc45e`, `--bad:#ff6b80`,
12–16px rounded cards, pill chips, dark scheme. NEW `theme/LolaAigenticTheme.kt`
ports that palette 1:1 into a Material3 `darkColorScheme` (accent→primary,
panel2→surface, panel→surfaceVariant, line→outline, user-bubble→primaryContainer)
and is applied **app-wide at the composition root** — chat, agents manager,
settings hub, cloud providers and the model dialog all inherit the identity.

### The three screenshot fixes

1. **No notification-header overlap**: `enableEdgeToEdge()` + the root
   `Surface` is padded with `statusBarsPadding()` — content starts BELOW the
   status bar while the navy background stays behind the icons. Every
   sub-screen renders inside that Surface, so they're all inset.
2. **Agent selection above the chat box**: the old "agent: x … clear" chip at
   the TOP is replaced by a pill-chip SELECTOR row (`AgentPill`, the Aigentic
   `.chip` style) directly above the composer — `agent:` label + `selected:`
   state + a `none` pill + one pill per roster agent (`name · capability`),
   scrollable, wired to `bridge.selectedAgent` (+ observable mirror). Roster
   loads from the persisted store, re-keyed on `showAgents` so agents created
   in the manager appear immediately. `none` = plain prompt (byte-identical).
3. **Manage model / cloud provider verified**: both are hub categories that
   open the UNCHANGED `ModelDialog` / `LolaProviderSettingsScreen` (navigation
   callbacks, no duplicated state); the hub is reachable from the chat header
   `Settings` button — the JVM build + gates pin the wiring.

### Gate (NEW `lola_android_aigentic_ui.py`, 7 checks)

`aigentic_theme_file`, `aigentic_palette` (exact old hex values),
`theme_applied_in_mainactivity` (app-wide), `edge_to_edge_enabled`,
`content_insets_below_status_bar` (`statusBarsPadding()`),
`agent_selector_above_composer`, `agent_selector_wires_bridge`.
RED on base: 4/7 fail (the 3 theme/inset + selector checks); GREEN: 7/7.
Triple-registered (lola.py `--android-aigentic-ui-smoke`, stack-verify
modules+stages, workflow paths/compile/smoke).

## Recheck #6 (2026-10-17: "how i want to work offline/online, how to import any document in folder?, please use lola aigentic ui, the problem still persist")

Anam's "the problem still persist" = the **LAYOUT** was still missing (recheck #5
ported the COLORS). The old app (commit `1b640d8`, index.html) was a **tabbed
app with a fixed bottom nav** — Chat / Works / Models / Plugins / Settings — and
that structure is what the single-screen native app lacked. Also: he asked how
offline/online works and how to import a **folder** of documents.

### v2 shell (NEW `shell/LolaV2Shell.kt` — the default screen)

The old app's bottom nav, rebuilt natively. `MainActivity` now mounts
`LolaV2Shell` (was the bare chat screen). Tabs, reusing the existing gated
screens (no chat logic duplicated):
- **Chat** — `LolaLiveChatScreen` (unchanged), now with an optional
  `worksCorpus` param (default null = byte-identical).
- **Works** — `works/WorksTabScreen`: import a FOLDER (SAF OpenDocumentTree),
  every document read OFF-DEVICE (PDF incl. scanned-OCR, images, txt/md/csv,
  office), "Ask about these documents" hands the corpus to the Chat tab.
- **Models** — the offline catalog (`ModelDialog`) as the tab body.
- **Plugins** — the agent tools (`local_answer`, `recall`).
- **Settings** — the categorized hub (recheck #4).

### Works engine (NEW `works/DocumentWorks.kt` + `works/WorksTabScreen.kt`)

`importTree(dir, reader)` walks a folder (recursively), reads every
`SUPPORTED` extension via the SAME off-device `DocumentReader` the chat uses
(PDF text → on-device ML Kit OCR for scans → images → office), and reports
`readCount / skippedCount / totalChars` honestly (an `OcrNeeded` doc is counted
skipped, never faked). `promptContext(corpus)` turns the corpus into prompt
context with a per-doc + total budget. `copyTreeToDir` copies a SAF tree uri
into a local dir the reader can walk (SAF uris aren't plain File paths).
The chat prefixes the context to the SENT prompt (not the displayed bubble)
only when a corpus is present — no corpus ⇒ the exact pre-change prompt.

### How offline/online works (the answer, also in-app)

- **Offline** = LOCAL_ONLY routing + an on-device GGUF (Models tab) for the
  brain + Works reading documents off-device + on-device OCR. Zero network.
- **Online** = AUTO / CLOUD routing using a saved cloud key (ChatGPT/Minda/
  Groq, Cloud provider in Settings). CLOUD = cloud-first.

### Gate (NEW `lola_android_v2_shell.py`, 7 checks)

`v2_shell_exists`, `v2_bottom_nav_tabs` (the 5-tab list), `shell_is_default_screen`
(Mount in MainActivity), `works_folder_import` (importTree + walkTopDown +
OpenDocumentTree), `works_reads_offline` (same reader, Text/OcrNeeded),
`works_corpus_feeds_chat`, `works_jvm_tests`. RED on base: 6/7 fail. GREEN: 7/7.
Triple-registered (lola.py `--android-v2-shell-smoke`, stack-verify
modules+stages, workflow paths/compile/smoke).

**Evidence (recheck #6):** gate 7/7; JVM **252/0** (4 new DocumentWorksTest:
recursive import + skip, per-doc outcomes, prompt-context budget); all 11
Android gates green; pytest **1575/0**; BUILD SUCCESSFUL. String-template
`$docs.size` → `${docs.size}` trap logged.

## Offline deep-dive (2026-10-17: "please check offline still rubbish, deepdive other sources to improve")

Empirical investigation (baked a host copy of the pinned llama.cpp d812350 /
0.6.0 + a 3-model bake-off: Qwen3-0.6B, SmolLM2-135M, Llama-3.2-1B) found
FOUR root causes, all fixed and gate-locked:

1. **STUB RUNTIME (the big one).** CMake looked for llama.cpp at
   `<repo>/third_party/llama.cpp` (5 levels up from `cpp/`) but every
   provisioner (CI + local) puts it at `<repo>/android/third_party/llama.cpp`
   (4 up) → `LOLA_HAS_LLAMA_CPP` was never defined → the shipped
   `liblola_llama.so` was a 306 KB stub with **0 `llama_` symbols** → every
   offline model load failed with "Native GGUF runtime unavailable or model
   load failed". After the fix the APK ships `liblola_llama.so` (30 `llama_`
   symbols) + `libllama.so`/`libggml*.so` (DT_NEEDED chain complete, both
   ABIs). `CMakeLists.txt` now accepts both provision paths.
2. **Honest runtime state.** `nativeRuntimePackaged()` (JNI) →
   `GgufLocalEngine.nativeBridgePackaged()` → `AndroidModelLoader.runtimePackaged()`
   → Models tab WARNS before a download when the build is a stub ("This build
   does not include the on-device inference engine…") instead of a silent
   100%-then-fail.
3. **DEAD CATALOG.** ggml-org SmolLM2 135M/360M Q8_0 resolve URLs now return
   HTTP 401 anonymously. New byte-verified (Range GET → "GGUF" magic)
   allow-list: Qwen3-0.6B Q4_K_M (~397 MB, recommended — clean complete
   answers in the bake-off), SmolLM2 135M/360M Q4_K_M (bartowski, fastest),
   Qwen3 1.7B Q4_0 (~1.1 GB, best quality).
4. **BAD SAMPLER / NO TEMPLATE.** (a) No repeat penalty → small models looped;
   now `llama_sampler_init_penalties(n_vocab, 64, 1.1f, 0, 0)` (the 0.6.0 API,
   after top-k/top-p per the header note). (b) 128-token cap cut thinking
   models mid-answer (Qwen3 spends ~40 tokens thinking first);
   `GgufRuntimeConfig` defaults → 4096 ctx / 512 output (governor still scales
   down under thermal pressure; JNI/C++ ceilings widened to 8192). (c) Raw
   text fed to instruct models; the JNI now applies the model's OWN chat
   template via `llama_model_chat_template` + `llama_chat_apply_template`
   (verified at the pin: it recognises Qwen's jinja template) with
   `OFFLINE_DEFAULT_SYSTEM` (the agent persona overrides via request.system;
   no-template models fall back to the pre-change "system\n\nprompt").
   Works corpus context is now mode-aware (local 6k chars fits the 4096 ctx;
   CLOUD 120k).

### Gate (NEW `lola_android_offline_deepdive.py`, 7 checks)

`cmake_accepts_android_third_party` (candidate loop, not just the old path),
`runtime_packaged_flag` (JNI→engine→loader→dialog chain),
`catalog_dropped_401_repos`, `catalog_allow_list_intact`,
`sampler_repeat_penalty`, `token_budgets_raised`, `chat_template_applied`.
RED on base e4f19b3: 6/7 fail. GREEN: 7/7. Triple-registered (lola.py
`--android-offline-deepdive-smoke`, stack-verify modules+stages, workflow
paths/compile/smoke).

**Evidence (offline deep-dive):** gate 7/7; JVM **253/0** (+1 catalog test);
all 12 Android gates green; pytest **1577/0**; BUILD SUCCESSFUL; APK `lib/
arm64-v8a/` = liblola_llama.so (30 `llama_` symbols, was 0) + libllama.so
(9.8 MB) + libggml{,-cpu,-base}.so, DT_NEEDED chain complete for both ABIs;
21 OCR assets still bundled. Bake-off numbers: Qwen3-0.6B ~5 t/s clean answer
at n=512/rep 1.1 (was cut mid-sentence at n=128); SmolLM2-135M ~14 t/s
(correct but weaker); Llama-3.2-1B ~2.5 t/s (too slow for the budget).

## Out of scope (next)

- Mini chat overlay (draggable floating bubble over all tabs — already in
  Anam's direction; the app is currently single-screen so the overlay's host
  tabs land with a multi-tab shell).
- Per-session naming / multiple parallel conversations (currently one
  conversation + New-chat).
- Export/import of the history.

Merge = Fatah's call. Stacked on #228 (→ #221).
